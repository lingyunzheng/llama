
package com.example.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.FloatBuffer

object OcrOnnxEngine {

    private lateinit var env: OrtEnvironment
    private lateinit var session: OrtSession
    private var initialized = false

    /**
     * 在 Application 或首个使用前初始化
     */
    fun init(context: Context, modelAssetPath: String = "models/ocr_det.onnx") {
        if (initialized) return

        env = OrtEnvironment.getEnvironment()
        val modelBytes = loadModelFromAssets(context, modelAssetPath)
        val sessionOptions = OrtSession.SessionOptions()
        // 如需 NNAPI / XNNPACK 可在这里配置 Execution Provider

        session = env.createSession(modelBytes, sessionOptions)
        initialized = true
    }

    /**
     * 从 assets 读取 onnx 模型
     */
    private fun loadModelFromAssets(context: Context, assetPath: String): ByteArray {
        val am = context.assets
        val inputStream: InputStream = am.open(assetPath)
        val buffer = ByteArrayOutputStream()
        val data = ByteArray(8 * 1024)
        var nRead: Int
        while (true) {
            nRead = inputStream.read(data, 0, data.size)
            if (nRead == -1) break
            buffer.write(data, 0, nRead)
        }
        buffer.flush()
        return buffer.toByteArray()
    }

    /**
     * 示例：对一张 Bitmap 执行推理
     * 这里假设模型输入是 1x3x640x640，输出是 float 数组，你可以按需要修改
     */
    fun run(bitmap: Bitmap): FloatArray {
        check(initialized) { "OcrOnnxEngine not initialized, call init(context) first." }

        val inputWidth = 640
        val inputHeight = 640

        // 1. 预处理 Bitmap -> FloatArray (NCHW, RGB, [0,1])
        val inputFloats = preprocessBitmapToNCHW(bitmap, inputWidth, inputHeight)

        // 2. 创建 OnnxTensor
        val shape = longArrayOf(1L, 3L, inputHeight.toLong(), inputWidth.toLong())
        val floatBuffer = FloatBuffer.wrap(inputFloats)
        val inputTensor = OnnxTensor.createTensor(env, floatBuffer, shape)

        // 3. 准备输入 map（取第一个 input 名称）
        val inputName = session.inputNames.iterator().next()
        val inputs = mapOf<String, OnnxTensor>(inputName to inputTensor)

        // 4. 执行推理
        session.run(inputs).use { result ->
            val firstOutput = result[0]
            // 根据你的模型实际输出类型修改这里
            // 示例：假设输出为 1xN
            val output = firstOutput.value as Array<FloatArray>  // [1][N]
            return output[0]
        }
    }

    /**
     * Bitmap 预处理：缩放到 (dstW, dstH)，转换为 NCHW, RGB, [0,1]
     */
    private fun preprocessBitmapToNCHW(
        src: Bitmap,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        val resized = Bitmap.createScaledBitmap(src, dstW, dstH, true)

        val inputChannels = 3
        val floatValues = FloatArray(1 * inputChannels * dstH * dstW)

        val imageSize = dstW * dstH
        var idx = 0

        for (y in 0 until dstH) {
            for (x in 0 until dstW) {
                val pixel = resized.getPixel(x, y)

                val r = ((pixel shr 16) and 0xFF) / 255f
                val g = ((pixel shr 8) and 0xFF) / 255f
                val b = (pixel and 0xFF) / 255f

                // NCHW：全部 R 在前，再全部 G，再全部 B
                floatValues[idx] = r
                floatValues[idx + imageSize] = g
                floatValues[idx + 2 * imageSize] = b

                idx++
            }
        }

        return floatValues
    }
}
