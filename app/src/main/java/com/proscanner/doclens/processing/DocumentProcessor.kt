package com.proscanner.doclens.processing

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max

enum class ScanFilter(val label: String) {
    MAGIC_COLOR("ألوان احترافية"),
    DOCUMENT_BW("مستند أبيض وأسود"),
    WHITEBOARD("سبورة / تبييض"),
    GRAYSCALE("رمادي"),
    ORIGINAL("أصلي")
}

object DocumentProcessor {

    fun warpDocument(source: Bitmap, normalizedCorners: List<PointF>): Bitmap {
        val w = source.width.toDouble()
        val h = source.height.toDouble()

        val tl = Point(normalizedCorners[0].x * w, normalizedCorners[0].y * h)
        val tr = Point(normalizedCorners[1].x * w, normalizedCorners[1].y * h)
        val br = Point(normalizedCorners[2].x * w, normalizedCorners[2].y * h)
        val bl = Point(normalizedCorners[3].x * w, normalizedCorners[3].y * h)

        val widthTop = hypot(tr.x - tl.x, tr.y - tl.y)
        val widthBottom = hypot(br.x - bl.x, br.y - bl.y)
        val maxWidth = max(widthTop, widthBottom).toInt().coerceAtLeast(200)

        val heightRight = hypot(tr.x - br.x, tr.y - br.y)
        val heightLeft = hypot(tl.x - bl.x, tl.y - bl.y)
        val maxHeight = max(heightRight, heightLeft).toInt().coerceAtLeast(200)

        val srcMat = Mat()
        Utils.bitmapToMat(source, srcMat)

        val srcPts = MatOfPoint2f(tl, tr, br, bl)
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0),
            Point((maxWidth - 1).toDouble(), 0.0),
            Point((maxWidth - 1).toDouble(), (maxHeight - 1).toDouble()),
            Point(0.0, (maxHeight - 1).toDouble())
        )

        val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val warped = Mat()
        Imgproc.warpPerspective(
            srcMat, warped, transform,
            Size(maxWidth.toDouble(), maxHeight.toDouble()),
            Imgproc.INTER_CUBIC
        )

        val outBitmap = Bitmap.createBitmap(maxWidth, maxHeight, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(warped, outBitmap)

        srcMat.release()
        srcPts.release()
        dstPts.release()
        transform.release()
        warped.release()
        return outBitmap
    }

    fun applyFilter(bitmap: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return bitmap.copy(Bitmap.Config.ARGB_8888, false)

        val src = Mat()
        Utils.bitmapToMat(bitmap, src)
        val rgb = Mat()
        Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
        val result = Mat()

        when (filter) {
            ScanFilter.MAGIC_COLOR -> {
                val bg = Mat()
                Imgproc.medianBlur(rgb, bg, 41)
                val normalized = Mat()
                Core.divide(rgb, bg, normalized, 255.0)

                val lab = Mat()
                Imgproc.cvtColor(normalized, lab, Imgproc.COLOR_RGB2Lab)
                val channels = ArrayList<Mat>()
                Core.split(lab, channels)
                val clahe = Imgproc.createCLAHE(2.2, Size(8.0, 8.0))
                clahe.apply(channels[0], channels[0])
                Core.merge(channels, lab)
                Imgproc.cvtColor(lab, result, Imgproc.COLOR_Lab2RGB)

                val blurred = Mat()
                Imgproc.GaussianBlur(result, blurred, Size(0.0, 0.0), 2.0)
                Core.addWeighted(result, 1.45, blurred, -0.45, 0.0, result)

                bg.release()
                normalized.release()
                lab.release()
                blurred.release()
                channels.forEach { it.release() }
            }

            ScanFilter.DOCUMENT_BW -> {
                val gray = Mat()
                Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
                Imgproc.GaussianBlur(gray, gray, Size(3.0, 3.0), 0.0)
                val bw = Mat()
                Imgproc.adaptiveThreshold(
                    gray, bw, 255.0,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                    Imgproc.THRESH_BINARY, 21, 12.0
                )
                Imgproc.cvtColor(bw, result, Imgproc.COLOR_GRAY2RGB)
                gray.release()
                bw.release()
            }

            ScanFilter.WHITEBOARD -> {
                val bg = Mat()
                val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(25.0, 25.0))
                Imgproc.morphologyEx(rgb, bg, Imgproc.MORPH_CLOSE, kernel)
                Core.divide(rgb, bg, result, 255.0)
                result.convertTo(result, -1, 1.25, -15.0)
                bg.release()
                kernel.release()
            }

            ScanFilter.GRAYSCALE -> {
                val gray = Mat()
                Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
                val clahe = Imgproc.createCLAHE(2.0, Size(8.0, 8.0))
                clahe.apply(gray, gray)
                Imgproc.cvtColor(gray, result, Imgproc.COLOR_GRAY2RGB)
                gray.release()
            }

            ScanFilter.ORIGINAL -> rgb.copyTo(result)
        }

        val rgbaOut = Mat()
        Imgproc.cvtColor(result, rgbaOut, Imgproc.COLOR_RGB2RGBA)
        val outBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgbaOut, outBitmap)

        src.release()
        rgb.release()
        result.release()
        rgbaOut.release()
        return outBitmap
    }

    fun mergeIdCardFrontAndBack(front: Bitmap, back: Bitmap): Bitmap {
        val pageWidth = 1240
        val pageHeight = 1754
        val cardWidth = 960
        val cardHeight = 605

        val canvasBitmap = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val borderPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        val left = (pageWidth - cardWidth) / 2f
        val topFront = 220f
        val topBack = topFront + cardHeight + 120f

        val frontRect = RectF(left, topFront, left + cardWidth, topFront + cardHeight)
        val backRect = RectF(left, topBack, left + cardWidth, topBack + cardHeight)

        canvas.drawBitmap(front, null, frontRect, paint)
        canvas.drawRect(frontRect, borderPaint)

        canvas.drawBitmap(back, null, backRect, paint)
        canvas.drawRect(backRect, borderPaint)

        return canvasBitmap
    }

    fun saveImageToGallery(context: Context, bitmap: Bitmap, fileName: String): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$fileName.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ProDocScanner")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        return true
    }

    fun exportAsPdf(context: Context, bitmap: Bitmap, fileName: String): File {
        val pdfDoc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1).create()
        val page = pdfDoc.startPage(pageInfo)
        page.canvas.drawBitmap(bitmap, 0f, 0f, null)
        pdfDoc.finishPage(page)

        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val file = File(dir, "$fileName.pdf")
        FileOutputStream(file).use { pdfDoc.writeTo(it) }
        pdfDoc.close()
        return file
    }
}
