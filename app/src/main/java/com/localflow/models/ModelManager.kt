package com.localflow.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ModelInfo(val name: String, val file: File, val sizeBytes: Long, val error: String?) {
    val valid: Boolean get() = error == null
}

object ModelManager {
    private const val GGML_MAGIC = 0x67676d6c          // "ggml" little-endian, whisper.cpp model header
    const val MIN_SIZE_BYTES = 10L * 1024 * 1024        // smallest real model (tiny.en q5) is ~30 MB
    private val AUDIO_STATES = setOf(384, 512, 768, 1024, 1280)

    fun dir(ctx: Context): File =
        (ctx.getExternalFilesDir("models") ?: File(ctx.filesDir, "models")).also { it.mkdirs() }

    /** Pure function so it can be unit tested. Returns an error message or null if the header looks valid. */
    fun validateHeader(header: ByteArray, sizeBytes: Long): String? {
        if (sizeBytes < MIN_SIZE_BYTES) return "File too small (${sizeBytes / 1024} KB) - not a Whisper model"
        if (header.size < 48) return "File too short to contain a model header"
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        if (b.getInt(0) != GGML_MAGIC) return "Not a whisper.cpp ggml model (bad magic number)"
        val audioState = b.getInt(12)
        val mels = b.getInt(40)   // header: magic, n_vocab, n_audio_ctx, n_audio_state(12) ... n_text_layer(36), n_mels(40), ftype(44)
        if (audioState !in AUDIO_STATES || (mels != 80 && mels != 128)) return "Unsupported or corrupted model header"
        return null
    }

    fun inspect(file: File): ModelInfo {
        val err = try {
            val head = ByteArray(48)
            file.inputStream().use { it.read(head) }
            validateHeader(head, file.length())
        } catch (e: Exception) { "Cannot read file: ${e.message}" }
        return ModelInfo(file.name, file, file.length(), err)
    }

    fun list(ctx: Context): List<ModelInfo> =
        dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".bin") }
            ?.sortedBy { it.name }?.map { inspect(it) } ?: emptyList()

    /** Active model if valid, otherwise the first valid model, otherwise null. */
    fun resolve(ctx: Context, activeName: String): ModelInfo? {
        val all = list(ctx).filter { it.valid }
        return all.firstOrNull { it.name == activeName } ?: all.firstOrNull()
    }

    fun delete(info: ModelInfo): Boolean = info.file.delete()

    /** Copies a picked file (SAF) into the models dir, then validates it; invalid files are removed. */
    suspend fun import(ctx: Context, uri: Uri): Result<ModelInfo> = withContext(Dispatchers.IO) {
        try {
            var name = "model.bin"
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
            name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (!name.endsWith(".bin")) name += ".bin"
            val tmp = File(dir(ctx), "$name.part")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
            } ?: return@withContext Result.failure(Exception("Cannot open the selected file"))
            val info = inspect(tmp)
            if (!info.valid) {
                tmp.delete()
                return@withContext Result.failure(Exception(info.error))
            }
            val dest = File(dir(ctx), name)
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                return@withContext Result.failure(Exception("Could not save model"))
            }
            Result.success(inspect(dest))
        } catch (e: Exception) {
            Result.failure(Exception("Import failed: ${e.message}"))
        }
    }
}
