package com.haven.assistant.ai.models

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.haven.assistant.ai.llm.GgufEngine
import com.haven.assistant.ai.stt.SttEngine
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface ModelResult {
    data class Success(val name: String) : ModelResult
    data class Failure(val message: String) : ModelResult
}

/** Lists, imports, selects, renames and deletes model files. */
class ModelRepository(context: Context) {

    private val context = context.applicationContext
    private val settings = AppSettings(context)
    private val folder: File
        get() = File(context.filesDir, AppConstants.MODELS_DIR).apply { mkdirs() }

    fun list(): List<ModelFileInfo> =
        folder.listFiles().orEmpty()
            .filter { it.isFile }
            .mapNotNull { file ->
                val format = ModelFormat.of(file.name) ?: return@mapNotNull null
                ModelFileInfo(
                    file = file,
                    format = format,
                    sizeBytes = file.length(),
                    isMainChat = file.name == settings.mainModel,
                    isMainStt = file.name == settings.mainSttModel,
                )
            }
            .sortedBy { it.fileName.lowercase() }

    fun freeBytes(): Long = StatFs(context.filesDir.path).availableBytes

    /** Copies a picked file into the app. Only one copy runs at a time. */
    suspend fun import(uri: Uri): ModelResult = withContext(Dispatchers.IO) {
        importLock.withLock {
            var partial: File? = null
            try {
                val (rawName, size) = describe(uri)
                val name = rawName.substringAfterLast('/')
                val format = ModelFormat.of(name)
                    ?: return@withLock ModelResult.Failure("Only .gguf, .litertlm, and .bin files are supported")

                // Remove leftovers from a copy that was interrupted.
                folder.listFiles { file -> file.extension == "part" }?.forEach { it.delete() }
                if (size > freeBytes()) {
                    return@withLock ModelResult.Failure("Not enough free space for this model")
                }

                // Copy under a temporary name, so a half-copied model is never listed.
                val temp = File(folder, "import.part").also { partial = it }
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot open the file")
                input.use { source ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                if (temp.length() == 0L) throw IOException("The file is empty")

                val target = unusedFile(name)
                if (!temp.renameTo(target)) throw IOException("Cannot save the file")

                if (format.canChat && settings.mainModel.isEmpty()) settings.mainModel = target.name
                if (format.canTranscribe && settings.mainSttModel.isEmpty()) {
                    settings.mainSttModel = target.name
                }
                ModelResult.Success(target.nameWithoutExtension)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelResult.Failure("Could not copy model file")
            } finally {
                partial?.delete()
            }
        }
    }

    fun setMainChat(model: ModelFileInfo): ModelResult {
        if (!model.format.canChat) return ModelResult.Failure("Chat needs a .gguf model")
        GgufEngine.unload()
        settings.mainModel = model.fileName
        return ModelResult.Success(model.displayName)
    }

    fun setMainStt(model: ModelFileInfo): ModelResult {
        if (!model.format.canTranscribe) return ModelResult.Failure("Voice-to-text needs a .bin model")
        SttEngine.unload()
        settings.mainSttModel = model.fileName
        return ModelResult.Success(model.displayName)
    }

    fun rename(model: ModelFileInfo, newName: String): ModelResult {
        val base = newName.trim().replace("/", "_")
        if (base.isEmpty()) return ModelResult.Failure("Name cannot be empty")

        val target = File(folder, "$base.${model.file.extension}")
        if (target == model.file) return ModelResult.Success(base)
        if (target.exists()) return ModelResult.Failure("A model with that name already exists")

        release(model)
        if (!model.file.renameTo(target)) return ModelResult.Failure("Could not rename model")

        if (model.fileName == settings.mainModel) settings.mainModel = target.name
        if (model.fileName == settings.mainSttModel) settings.mainSttModel = target.name
        return ModelResult.Success(base)
    }

    fun delete(model: ModelFileInfo): ModelResult {
        release(model)
        if (!model.file.delete()) return ModelResult.Failure("Could not delete model")

        if (model.fileName == settings.mainModel) settings.mainModel = ""
        if (model.fileName == settings.mainSttModel) settings.mainSttModel = ""
        return ModelResult.Success(model.displayName)
    }

    private fun release(model: ModelFileInfo) {
        GgufEngine.unloadIfMatches(model.fileName)
        if (model.fileName == settings.mainSttModel) SttEngine.unload()
    }

    private fun describe(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
        var size = 0L
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) cursor.getString(nameColumn)?.takeIf { it.isNotBlank() }?.let { name = it }
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
            }
        }
        return name to size
    }

    /** "model.gguf", then "model_2.gguf", and so on. */
    private fun unusedFile(name: String): File {
        val first = File(folder, name)
        if (!first.exists()) return first
        return generateSequence(2) { it + 1 }
            .map { File(folder, "${first.nameWithoutExtension}_$it.${first.extension}") }
            .first { !it.exists() }
    }

    private companion object {
        /** Shared, so two screens can never copy at the same time. */
        val importLock = Mutex()
    }
}
