package com.localflow.kb

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore

/** Something the user just copied or screenshotted, offered in the suggestion bar. */
sealed class ClipChip {
    abstract val time: Long

    data class Text(val text: String, override val time: Long) : ClipChip() {
        /** One short line for the chip. */
        val preview: String get() = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.let { if (it.length > 60) it.take(59) + "…" else it } ?: ""
    }

    class Image(val uri: Uri, val mime: String, val label: String, override val time: Long) : ClipChip() {
        @Volatile var thumb: Bitmap? = null
    }

    companion object {
        /** How long a fresh item stays in the bar. */
        const val LIFETIME_MS = 3 * 60 * 1000L
    }
}

/** Watches for new screenshots (needs photo access, which the user grants in the app). Nothing leaves the phone. */
class ScreenshotWatcher(private val ctx: Context, private val onShot: (ClipChip.Image) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var lastId = -1L
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { latest()?.let(onShot) }
    }

    fun start() {
        try {
            ctx.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
            latest()?.let { lastId = it.uri.lastPathSegment?.toLongOrNull() ?: lastId }   // ignore screenshots taken before we started
        } catch (_: Exception) {}
    }

    fun stop() { try { ctx.contentResolver.unregisterContentObserver(observer) } catch (_: Exception) {} }

    private fun latest(): ClipChip.Image? {
        try {
            val now = System.currentTimeMillis() / 1000
            val proj = mutableListOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= 29) proj += MediaStore.Images.Media.RELATIVE_PATH
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj.toTypedArray(),
                "${MediaStore.Images.Media.DATE_ADDED} >= ?", arrayOf((now - 120).toString()), "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id == lastId) break
                    val path = if (Build.VERSION.SDK_INT >= 29) c.getString(3) else null
                    if (isScreenshot(c.getString(1), path)) {
                        lastId = id
                        return ClipChip.Image(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), c.getString(2) ?: "image/png", "Screenshot", System.currentTimeMillis())
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    companion object {
        /** Screenshots are named/stored by the system with "screenshot" (or "screen capture") in the file name or folder. */
        fun isScreenshot(name: String?, path: String?): Boolean {
            val s = ((name ?: "") + " " + (path ?: "")).lowercase().replace('_', ' ').replace('-', ' ')
            return "screenshot" in s || "screen shot" in s || "screen capture" in s || "screencap" in s
        }
    }
}
