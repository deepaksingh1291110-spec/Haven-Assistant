package com.haven.assistant.ai.models

import com.haven.assistant.core.util.SizeFormatter
import java.io.File

/** File types the app can import. */
enum class ModelFormat(val extension: String, val label: String) {
    GGUF("gguf", "GGUF"),
    LITERT_LM("litertlm", "LiteRT-LM"),
    WHISPER("bin", "BIN / Whisper");

    /** Only GGUF models can answer in chat. */
    val canChat: Boolean get() = this == GGUF

    /** Only whisper.cpp models can turn speech into text. */
    val canTranscribe: Boolean get() = this == WHISPER

    companion object {
        /** Returns null for unsupported files. */
        fun of(fileName: String): ModelFormat? {
            val extension = fileName.substringAfterLast('.', "")
            return entries.firstOrNull { it.extension.equals(extension, ignoreCase = true) }
        }
    }
}

/** One imported model, as shown on the Models screen. */
data class ModelFileInfo(
    val file: File,
    val format: ModelFormat,
    val sizeBytes: Long,
    val isMainChat: Boolean,
    val isMainStt: Boolean,
) {
    val fileName: String get() = file.name

    val displayName: String get() = file.nameWithoutExtension

    val details: String get() = "${format.label} \u2022 ${SizeFormatter.format(sizeBytes)}"

    val inUse: Boolean get() = isMainChat || isMainStt
}
