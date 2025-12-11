package com.example.llama

import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.UUID

// ✅ 必须定义在包级别，与 C++ FindClass 匹配
fun interface TokenCallback {
    fun onToken(token: String, type: Int)
}

class LLamaAndroid private constructor() {
    private val TAG = "LLamaAndroidKt"
    private var activeInstanceId: String? = null

    enum class TokenType {
        ANSWER, REASONING, UNKNOWN
    }

    data class TokenEventWithType(val text: String, val type: TokenType)

    // 智能检测器
    private inner class TokenTypeDetector {
        private var inThinkingBlock = false
        fun detectType(tokenStr: String): TokenType {
            // 支持多种格式的 think 标签
            if (tokenStr.contains("<think") || tokenStr.contains("<|think|>")) {
                inThinkingBlock = true
                return TokenType.REASONING
            }
            if (tokenStr.contains("</think") || tokenStr.contains("</|think|>")) {
                inThinkingBlock = false
                return TokenType.ANSWER
            }
            return if (inThinkingBlock) TokenType.REASONING else TokenType.ANSWER
        }
    }

    companion object {
        @Volatile
        private var _instance: LLamaAndroid? = null

        val instance: LLamaAndroid
            get() = _instance ?: synchronized(this) {
                _instance ?: LLamaAndroid().also { _instance = it }
            }

        fun reset() {
            _instance?.unload()
            _instance = null
        }

        init {
            try {
                System.loadLibrary("llama-android")
            } catch (e: UnsatisfiedLinkError) {
                Log.e("LLamaAndroidKt", "Failed to load library", e)
            }
        }
    }

    private external fun loadModelInstance(id: String, model: String, mmproj: String?): Boolean
    private external fun freeInstance(id: String)

    // ✅ 这里的参数必须和 C++ 一一对应
    private external fun generateStreamingInstance(
        id: String,
        prompt: String?,
        imagePath: String?,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float, // ✅ 新增参数
        callback: TokenCallback
    )

    fun load(modelPath: String): Boolean = loadVision(modelPath, null)

    fun loadVision(modelPath: String, mmprojPath: String?): Boolean {
        unload()
        val newId = UUID.randomUUID().toString()
        if (loadModelInstance(newId, modelPath, mmprojPath)) {
            activeInstanceId = newId
            return true
        }
        return false
    }

    fun unload() {
        activeInstanceId?.let { freeInstance(it) }
        activeInstanceId = null
    }

    fun send(
        message: String,
        imagePath: String? = null,
        maxTokens: Int = 4096,
        temperature: Float = 0.7f,
        topP: Float = 0.9f,
        topK: Int = 40,
        repeatPenalty: Float = 1.1f // ✅ 默认开启重复惩罚
    ): Flow<TokenEventWithType> = flow {
        val currentId = activeInstanceId ?: run {
            emit(TokenEventWithType("Error: Model not loaded", TokenType.UNKNOWN))
            return@flow
        }

        val channel = Channel<TokenEventWithType>(Channel.UNLIMITED)
        val detector = TokenTypeDetector()

        val callback = TokenCallback { token, _ ->
            if (token == "DONE") {
                channel.close()
            } else {
                val type = detector.detectType(token)
                channel.trySend(TokenEventWithType(token, type))
            }
        }

        val thread = Thread {
            generateStreamingInstance(
                currentId,
                message, // 直接传 raw prompt，让上层决定格式
                imagePath,
                maxTokens,
                temperature,
                topP,
                topK,
                repeatPenalty,
                callback
            )
        }
        thread.start()

        for (event in channel) {
            emit(event)
        }
    }
}
