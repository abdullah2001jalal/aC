package com.proscanner.doclens.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer

class EdgeDetectionEngine(context: Context) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val inputSize = 256

    init {
        val modelBytes = context.assets.open("lens/models/mnv2_ep42_wb_quant.ort").use {
            it.readBytes()
        }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = env.createSession(modelBytes, opts)
        inputName = session.inputNames.first()
    }

    /**
     * Returns 4 normalized corner points [0f..1f] ordered as:
     * [TopLeft, TopRight, BottomRight, BottomLeft]
     */
    fun detectDocumentCorners(bitmap: Bitmap): List<PointF>? {
        val resized = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        val floatBuffer = bitmapToNHWCBuffer(resized)
        val shape = longArrayOf(1L, inputSize.toLong(), inputSize.toLong(), 3L)

        var corners: List<PointF>? = null

        OnnxTensor.createTensor(env, floatBuffer, shape).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                val rawOutput = extractFlatFloatArray(result.get(0).value)
                if (rawOutput != null && rawOutput.size >= inputSize * inputSize) {
                    corners = extractQuadFromEdgeMap(rawOutput)
                }
            }
        }

        // OpenCV Canny fallback for small ID cards or low-contrast scenes
        if (corners == null) {
            corners = detectCornersFallbackOpenCV(resized)
        }

        if (resized != bitmap) resized.recycle()
        return corners
    }

    private fun bitmapToNHWCBuffer(bitmap: Bitmap): FloatBuffer {
        val pixels = IntArray(inputSize * inputSize)
        bitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        val buffer = FloatBuffer.allocate(inputSize * inputSize * 3)
        for (px in pixels) {
            val r = ((px shr 16) and 0xFF) / 255.0f
            val g = ((px shr 8) and 0xFF) / 255.0f
            val b = (px and 0xFF) / 255.0f
            buffer.put(r)
            buffer.put(g)
            buffer.put(b)
        }
        buffer.rewind()
        return buffer
    }

    private fun extractFlatFloatArray(value: Any?): FloatArray? {
        return when (value) {
            is Array<*> -> {
                val out = FloatArray(inputSize * inputSize)
                var idx = 0
                val batch = value[0] as? Array<*> ?: return null
                for (y in 0 until inputSize) {
                    val row = batch[y]
                    if (row is Array<*>) {
                        for (x in 0 until inputSize) {
                            val cell = row[x] as? FloatArray
                            out[idx++] = cell?.get(0) ?: 0f
                        }
                    } else if (row is FloatArray) {
                        for (x in 0 until inputSize) {
                            out[idx++] = row[x]
                        }
                    }
                }
                out
            }
            is FloatArray -> value
            else -> null
        }
    }

    private fun extractQuadFromEdgeMap(edgeMap: FloatArray): List<PointF>? {
        var minVal = Float.MAX_VALUE
        var maxVal = -Float.MAX_VALUE
        for (v in edgeMap) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val range = (maxVal - minVal).coerceAtLeast(1e-5f)

        val maskBytes = ByteArray(inputSize * inputSize)
        for (i in edgeMap.indices) {
            val norm = ((edgeMap[i] - minVal) / range * 255f).toInt().coerceIn(0, 255)
            maskBytes[i] = norm.toByte()
        }

        val maskMat = Mat(inputSize, inputSize, CvType.CV_8UC1)
        maskMat.put(0, 0, maskBytes)

        val binary = Mat()
        Imgproc.GaussianBlur(maskMat, maskMat, Size(5.0, 5.0), 0.0)
        Imgproc.threshold(maskMat, binary, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)

        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        Imgproc.morphologyEx(binary, binary, Imgproc.MORPH_CLOSE, kernel)

        val quad = findBestQuadContour(binary)
        maskMat.release()
        binary.release()
        kernel.release()
        return quad
    }

    private fun detectCornersFallbackOpenCV(resized: Bitmap): List<PointF>? {
        val rgba = Mat()
        val gray = Mat()
        val edges = Mat()
        Utils.bitmapToMat(resized, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)
        Imgproc.Canny(gray, edges, 50.0, 150.0)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        Imgproc.dilate(edges, edges, kernel)

        val quad = findBestQuadContour(edges)
        rgba.release()
        gray.release()
        edges.release()
        kernel.release()
        return quad
    }

    private fun findBestQuadContour(binaryMat: Mat): List<PointF>? {
        val contours = mutableListOf<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(
            binaryMat, contours, hierarchy,
            Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE
        )
        hierarchy.release()

        val minArea = (inputSize * inputSize) * 0.08
        var bestQuad: List<Point>? = null
        var maxArea = 0.0

        for (contour in contours) {
            val area = Imgproc.contourArea(contour)
            if (area < minArea || area <= maxArea) {
                contour.release()
                continue
            }

            val contour2f = MatOfPoint2f(*contour.toArray())
            val peri = Imgproc.arcLength(contour2f, true)
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(contour2f, approx, 0.025 * peri, true)

            val pts = approx.toList()
            if (pts.size == 4) {
                val convexCheck = MatOfPoint(*pts.toTypedArray())
                val isConvex = Imgproc.isContourConvex(convexCheck)
                convexCheck.release()
                if (isConvex) {
                    maxArea = area
                    bestQuad = pts
                }
            } else if (pts.size > 4 && area > maxArea) {
                val rect = Imgproc.minAreaRect(contour2f)
                val boxPts = Array(4) { Point() }
                rect.points(boxPts)
                maxArea = area
                bestQuad = boxPts.toList()
            }

            contour2f.release()
            approx.release()
            contour.release()
        }

        val ordered = bestQuad?.let { orderPoints(it) } ?: return null
        return ordered.map { p ->
            PointF(
                (p.x.toFloat() / inputSize).coerceIn(0f, 1f),
                (p.y.toFloat() / inputSize).coerceIn(0f, 1f)
            )
        }
    }

    private fun orderPoints(pts: List<Point>): List<Point> {
        val sortedBySum = pts.sortedBy { it.x + it.y }
        val topLeft = sortedBySum.first()
        val bottomRight = sortedBySum.last()
        val remaining = pts.filter { it != topLeft && it != bottomRight }
        val topRight = remaining.minByOrNull { it.y - it.x } ?: remaining[0]
        val bottomLeft = remaining.first { it != topRight }
        return listOf(topLeft, topRight, bottomRight, bottomLeft)
    }

    fun close() {
        session.close()
    }
}
