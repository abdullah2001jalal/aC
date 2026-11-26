package com.proscanner.doclens.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel

enum class DocCategory(val arabicLabel: String) {
    DOCUMENT("مستند ورقي"),
    WHITEBOARD("سبورة / عرض"),
    PHOTO_OR_ID("هوية / بطاقة")
}

class DocumentClassifier(context: Context) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val ortSession: OrtSession
    private val ortInputName: String
    private var tfliteInterpreter: Interpreter? = null
    private val inputSize = 256

    init {
        val ortBytes = context.assets.open("lens/models/triclass_doc_classifier.ort").use {
            it.readBytes()
        }
        ortSession = env.createSession(ortBytes, OrtSession.SessionOptions())
        ortInputName = ortSession.inputNames.first()

        try {
            val afd = context.assets.openFd("clf_model.tflite")
            val mapped = FileInputStream(afd.fileDescriptor).channel.map(
                FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length
            )
            tfliteInterpreter = Interpreter(mapped)
        } catch (_: Exception) {
            tfliteInterpreter = null
        }
    }

    fun classify(bitmap: Bitmap): DocCategory {
        val resized = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        val ortScores = runOrtClassifier(resized)
        val tfliteScores = runTfliteClassifier(resized)
        if (resized != bitmap) resized.recycle()

        val combined = FloatArray(3) { i ->
            val a = ortScores.getOrElse(i) { 0f }
            val b = tfliteScores?.getOrElse(i) { a } ?: a
            (a * 0.65f) + (b * 0.35f)
        }

        val bestIndex = combined.indices.maxByOrNull { combined[it] } ?: 0
        return when (bestIndex) {
            0 -> DocCategory.DOCUMENT
            1 -> DocCategory.WHITEBOARD
            else -> DocCategory.PHOTO_OR_ID
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun runOrtClassifier(bitmap: Bitmap): FloatArray {
        val pixels = IntArray(inputSize * inputSize)
        bitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)

        // triclass_doc_classifier.ort expects NCHW: [1, 3, 256, 256]
        val planeSize = inputSize * inputSize
        val data = FloatArray(3 * planeSize)
        for (i in pixels.indices) {
            val px = pixels[i]
            data[i] = ((px shr 16) and 0xFF) / 255.0f
            data[planeSize + i] = ((px shr 8) and 0xFF) / 255.0f
            data[2 * planeSize + i] = (px and 0xFF) / 255.0f
        }

        val tensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(data), longArrayOf(1L, 3L, inputSize.toLong(), inputSize.toLong())
        )
        tensor.use {
            ortSession.run(mapOf(ortInputName to it)).use { res ->
                val out = res.get(0).value as? Array<FloatArray>
                return out?.get(0) ?: floatArrayOf(1f, 0f, 0f)
            }
        }
    }

    private fun runTfliteClassifier(bitmap: Bitmap): FloatArray? {
        val interpreter = tfliteInterpreter ?: return null
        val inputBuffer = ByteBuffer.allocateDirect(4 * inputSize * inputSize * 3)
            .order(ByteOrder.nativeOrder())
        val pixels = IntArray(inputSize * inputSize)
        bitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)

        for (px in pixels) {
            inputBuffer.putFloat(((px shr 16) and 0xFF) / 255.0f)
            inputBuffer.putFloat(((px shr 8) and 0xFF) / 255.0f)
            inputBuffer.putFloat((px and 0xFF) / 255.0f)
        }
        val output = Array(1) { FloatArray(3) }
        interpreter.run(inputBuffer, output)
        return output[0]
    }

    fun close() {
        ortSession.close()
        tfliteInterpreter?.close()
    }
}
