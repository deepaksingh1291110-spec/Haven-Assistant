package com.haven.assistant.ai.stt

/**
 * Bridge to whisper_jni.cpp. The C++ function names must match this package and object:
 * Java_com_haven_assistant_ai_stt_SttNative_<function>.
 *
 * Do not make these functions "internal": Kotlin would rename them and break the link.
 * All calls can be slow or wait for each other, so never make them on the main thread.
 */
object SttNative {

    val isAvailable: Boolean = try {
        System.loadLibrary("haven_whisper")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun nativeInit(modelPath: String): Boolean

    external fun nativeFree()

    external fun nativeTranscribe(samples: FloatArray, language: String, threads: Int): String
}
