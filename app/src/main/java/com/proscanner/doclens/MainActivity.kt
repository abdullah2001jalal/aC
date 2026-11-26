package com.proscanner.doclens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.proscanner.doclens.ml.DocCategory
import com.proscanner.doclens.ml.DocumentClassifier
import com.proscanner.doclens.ml.EdgeDetectionEngine
import com.proscanner.doclens.processing.DocumentProcessor
import com.proscanner.doclens.processing.ScanFilter
import com.proscanner.doclens.ui.DocumentOverlayView
import org.opencv.android.OpenCVLoader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var resultImageView: ImageView
    private lateinit var overlayView: DocumentOverlayView
    private lateinit var statusBadge: TextView
    private lateinit var cameraControls: View
    private lateinit var editControls: View
    private lateinit var btnModeToggle: Button
    private lateinit var btnConfirmCrop: Button
    private lateinit var btnNextFilter: Button
    private lateinit var btnSaveImage: Button
    private lateinit var btnSavePdf: Button

    private lateinit var edgeEngine: EdgeDetectionEngine
    private lateinit var docClassifier: DocumentClassifier

    private var imageCapture: ImageCapture? = null
    private val mlExecutor = Executors.newSingleThreadExecutor()
    private val isAnalyzing = AtomicBoolean(false)

    private var capturedRawBitmap: Bitmap? = null
    private var croppedBaseBitmap: Bitmap? = null
    private var finalFilteredBitmap: Bitmap? = null

    private var isIdCardMode = false
    private var idFrontBitmap: Bitmap? = null
    private var currentFilterIndex = 0

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera()
        else Toast.makeText(this, "يجب منح صلاحية الكاميرا لتشغيل الماسح", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCVLoader.initLocal()
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        resultImageView = findViewById(R.id.resultImageView)
        overlayView = findViewById(R.id.overlayView)
        statusBadge = findViewById(R.id.statusBadge)
        cameraControls = findViewById(R.id.cameraControls)
        editControls = findViewById(R.id.editControls)
        btnModeToggle = findViewById(R.id.btnModeToggle)
        btnConfirmCrop = findViewById(R.id.btnConfirmCrop)
        btnNextFilter = findViewById(R.id.btnNextFilter)
        btnSaveImage = findViewById(R.id.btnSaveImage)
        btnSavePdf = findViewById(R.id.btnSavePdf)

        edgeEngine = EdgeDetectionEngine(this)
        docClassifier = DocumentClassifier(this)

        setupButtons()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupButtons() {
        btnModeToggle.setOnClickListener {
            isIdCardMode = !isIdCardMode
            idFrontBitmap = null
            btnModeToggle.text = if (isIdCardMode) "وضع: هوية (وجهين)" else "وضع: مستند"
            statusBadge.text = if (isIdCardMode) "التقط الوجه الأمامي للهوية" else "وجّه الكاميرا نحو المستند"
        }

        findViewById<Button>(R.id.btnCapture).setOnClickListener { capturePhoto() }
        btnConfirmCrop.setOnClickListener { performWarpAndEnhance() }

        btnNextFilter.setOnClickListener {
            val base = croppedBaseBitmap ?: return@setOnClickListener
            val filters = ScanFilter.entries
            currentFilterIndex = (currentFilterIndex + 1) % filters.size
            val chosen = filters[currentFilterIndex]
            statusBadge.text = "الفلتر: ${chosen.label}"
            mlExecutor.execute {
                val processed = DocumentProcessor.applyFilter(base, chosen)
                finalFilteredBitmap = processed
                runOnUiThread {
                    resultImageView.scaleType = ImageView.ScaleType.FIT_CENTER
                    resultImageView.setImageBitmap(processed)
                }
            }
        }

        btnSaveImage.setOnClickListener {
            val bmp = finalFilteredBitmap ?: return@setOnClickListener
            val ok = DocumentProcessor.saveImageToGallery(this, bmp, "Scan_${System.currentTimeMillis()}")
            Toast.makeText(this, if (ok) "تم حفظ الصورة في المعرض" else "فشل الحفظ", Toast.LENGTH_SHORT).show()
        }

        btnSavePdf.setOnClickListener {
            val bmp = finalFilteredBitmap ?: return@setOnClickListener
            val file = DocumentProcessor.exportAsPdf(this, bmp, "Scan_${System.currentTimeMillis()}")
            Toast.makeText(this, "تم حفظ PDF في: ${file.name}", Toast.LENGTH_LONG).show()
        }

        findViewById<Button>(R.id.btnRetake).setOnClickListener { resetToCameraMode() }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val cameraProvider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build()

            val analyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also { analysis ->
                    analysis.setAnalyzer(mlExecutor) { proxy ->
                        if (isAnalyzing.compareAndSet(false, true)) {
                            try {
                                val bmp = proxy.toBitmap()
                                val rotated = rotateBitmap(bmp, proxy.imageInfo.rotationDegrees.toFloat())
                                val corners = edgeEngine.detectDocumentCorners(rotated)
                                runOnUiThread { overlayView.updateCorners(corners) }
                                if (rotated != bmp) rotated.recycle()
                                bmp.recycle()
                            } finally {
                                isAnalyzing.set(false)
                                proxy.close()
                            }
                        } else {
                            proxy.close()
                        }
                    }
                }

            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analyzer
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capturePhoto() {
        val capture = imageCapture ?: return
        statusBadge.text = "جاري الالتقاط..."
        capture.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val rawBmp = imageProxyToBitmap(image)
                    val rotation = image.imageInfo.rotationDegrees.toFloat()
                    image.close()

                    mlExecutor.execute {
                        val upright = rotateBitmap(rawBmp, rotation)
                        val detectedCorners = edgeEngine.detectDocumentCorners(upright)
                        capturedRawBitmap = upright

                        runOnUiThread {
                            previewView.visibility = View.INVISIBLE
                            resultImageView.visibility = View.VISIBLE
                            resultImageView.scaleType = ImageView.ScaleType.FIT_XY
                            resultImageView.setImageBitmap(upright)

                            overlayView.setManualCorners(detectedCorners)
                            cameraControls.visibility = View.GONE
                            editControls.visibility = View.VISIBLE
                            btnConfirmCrop.visibility = View.VISIBLE
                            btnNextFilter.visibility = View.GONE
                            btnSaveImage.visibility = View.GONE
                            btnSavePdf.visibility = View.GONE
                            statusBadge.text = "اسحب الزوايا للتعديل ثم اضغط قص وتحسين"
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    statusBadge.text = "تعذر التقاط الصورة: ${exception.message}"
                }
            }
        )
    }

    private fun performWarpAndEnhance() {
        val raw = capturedRawBitmap ?: return
        val corners = overlayView.getCurrentNormalizedCorners()
        statusBadge.text = "جاري التصحيح والمعالجة..."

        mlExecutor.execute {
            val warped = DocumentProcessor.warpDocument(raw, corners)

            if (isIdCardMode && idFrontBitmap == null) {
                idFrontBitmap = DocumentProcessor.applyFilter(warped, ScanFilter.MAGIC_COLOR)
                runOnUiThread {
                    resetToCameraMode()
                    statusBadge.text = "تم حفظ الوجه الأمامي — الآن التقط الوجه الخلفي للهوية"
                }
                return@execute
            }

            val finalBase = if (isIdCardMode && idFrontBitmap != null) {
                val backEnhanced = DocumentProcessor.applyFilter(warped, ScanFilter.MAGIC_COLOR)
                val merged = DocumentProcessor.mergeIdCardFrontAndBack(idFrontBitmap!!, backEnhanced)
                idFrontBitmap = null
                merged
            } else {
                warped
            }

            val category = docClassifier.classify(finalBase)
            val autoFilter = when (category) {
                DocCategory.DOCUMENT -> ScanFilter.MAGIC_COLOR
                DocCategory.WHITEBOARD -> ScanFilter.WHITEBOARD
                DocCategory.PHOTO_OR_ID -> ScanFilter.ORIGINAL
            }
            currentFilterIndex = ScanFilter.entries.indexOf(autoFilter)
            val enhanced = DocumentProcessor.applyFilter(finalBase, autoFilter)

            croppedBaseBitmap = finalBase
            finalFilteredBitmap = enhanced

            runOnUiThread {
                overlayView.isEditable = false
                overlayView.updateCorners(null)
                resultImageView.scaleType = ImageView.ScaleType.FIT_CENTER
                resultImageView.setImageBitmap(enhanced)

                btnConfirmCrop.visibility = View.GONE
                btnNextFilter.visibility = View.VISIBLE
                btnSaveImage.visibility = View.VISIBLE
                btnSavePdf.visibility = View.VISIBLE
                statusBadge.text = "${category.arabicLabel} • ${autoFilter.label}"
            }
        }
    }

    private fun resetToCameraMode() {
        overlayView.isEditable = false
        overlayView.updateCorners(null)
        resultImageView.visibility = View.GONE
        previewView.visibility = View.VISIBLE
        editControls.visibility = View.GONE
        cameraControls.visibility = View.VISIBLE
        statusBadge.text = if (isIdCardMode) "التقط الوجه الأمامي للهوية" else "وجّه الكاميرا نحو المستند"
    }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap {
        return try {
            image.toBitmap()
        } catch (_: Exception) {
            val buffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }

    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    override fun onDestroy() {
        super.onDestroy()
        edgeEngine.close()
        docClassifier.close()
        mlExecutor.shutdown()
    }
}
