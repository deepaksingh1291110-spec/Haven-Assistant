package com.haven.assistant.ai.llm

/**
 * Bridge to gguf_jni.cpp. The C++ function names must match this package and object:
 * Java_com_haven_assistant_ai_llm_GgufNative_<function>.
 *
 * Do not make these functions "internal": Kotlin would rename them and break the link.
 * Some calls wait while a reply is being written, so never make them on the main thread.
 */
object GgufNative {

    /** Called from C++ by name, so keep "onToken" unchanged. */
    interface TokenCallback {
        fun onToken(piece: String)
    }

    val isAvailable: Boolean = try {
        System.loadLibrary("haven_gguf")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, pinBig: Boolean): Boolean

    external fun nativeUnload()

    external fun nativeStop()

    external fun nativeIsLoaded(): Boolean

    external fun nativeGetModelDesc(): String

    external fun nativeGetLastStats(): String

    external fun nativeGenerateStream(
        prompt: String,
        maxTokens: Int,
        temp: Float,
        topK: Int,
        topP: Float,
        seed: Long,
        nThreads: Int,
        pinBig: Boolean,
        kvCacheFile: String,
        kvCachePrefix: String,
        callback: TokenCallback,
    ): Boolean

    external fun nativePrefill(
        prompt: String,
        nThreads: Int,
        kvCacheFile: String,
        kvCachePrefix: String,
    ): Boolean
}