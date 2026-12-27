package com.mita.ai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.arm.aichat.gguf.GgufMetadataReader

/** Handles the user's GGUF file: SAF permission, header check, RAM check, /proc/self/fd path for llama.cpp. */
class ModelManager(private val ctx: Context, private val s: Settings, private val stats: SystemStats) {
    private var pfd: ParcelFileDescriptor? = null

    /** Called with the Uri returned by ACTION_OPEN_DOCUMENT. Returns a human readable description. */
    suspend fun onPicked(uri: Uri): String {
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { /* some providers do not support persistable grants */ }
        val reader = GgufMetadataReader.create()
        if (!reader.ensureSourceFileFormat(ctx, uri)) error(if (s.isRu) "Это не GGUF-файл" else "This is not a GGUF file")
        var name = "model.gguf"; var size = 0L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val z = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0) name = c.getString(n) ?: name
                if (z >= 0) size = c.getLong(z)
            }
        }
        var arch = ""
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                val md = reader.readStructuredMetadata(ins)
                arch = md.architecture?.architecture ?: ""
            }
        } catch (_: Exception) { }
        s.modelUri = uri.toString(); s.modelName = name; s.modelSize = size
        return "$name  ${"%.2f".format(size / 1e9)} GB  $arch"
    }

    fun stamp(): String = "${s.modelName}|${s.modelSize}"

    /** Opens the file and returns the path to give to llama.cpp. */
    fun open(): String {
        close()
        if (s.modelUri.isBlank()) error(if (s.isRu) "Сначала выбери GGUF-модель в настройках" else "Pick a GGUF model in settings first")
        val uri = s.modelUri.toUri()
        val need = s.modelSize / 1048576 + s.contextSize() / 1024 * 150L + 300
        // the file is mmap'ed, so the OS can drop other apps' cache: only the user's limit and the physical RAM are hard limits
        val budget = minOf(s.powerGb * 1024L, stats.totalMb() * 9 / 10)
        if (need > budget) {
            error(if (s.isRu) "Модель не влезет: нужно ~${need} МБ, доступно ~${budget} МБ (лимит ${s.powerGb} ГБ). Подними мощность в настройках или выбери модель поменьше."
            else "Model will not fit: needs ~$need MB, available ~$budget MB (limit ${s.powerGb} GB). Raise power in settings or pick a smaller model.")
        }
        var opened: ParcelFileDescriptor? = null
        try { opened = ctx.contentResolver.openFileDescriptor(uri, "r") } catch (_: Exception) { }
        val p = opened ?: error(if (s.isRu) "Нет доступа к файлу. Выбери модель заново." else "No access to the file. Pick the model again.")
        pfd = p
        return "/proc/self/fd/${p.fd}"
    }

    fun close() { try { pfd?.close() } catch (_: Exception) { }; pfd = null }
}
