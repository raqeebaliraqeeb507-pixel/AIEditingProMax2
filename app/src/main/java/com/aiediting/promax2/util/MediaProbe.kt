package com.aiediting.promax2.util

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns

/** Reads basic info (name, duration, image-or-video) from a content Uri. */
object MediaProbe {

    const val DEFAULT_IMAGE_DURATION_MS = 5_000L

    /** Images can be stretched on the timeline up to this length. */
    const val MAX_IMAGE_DURATION_MS = 60_000L

    data class Info(val name: String, val durationMs: Long, val isImage: Boolean)

    fun probe(context: Context, uri: Uri): Info {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        val name = displayName(context, uri)
        if (mime.startsWith("image/")) {
            return Info(name, 0L, isImage = true)
        }
        var duration = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            // Unreadable file: caller treats duration 0 as invalid.
        } finally {
            retriever.release()
        }
        return Info(name, duration, isImage = false)
    }

    fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) c.getString(idx)?.let { return it }
                    }
                }
        }
        return uri.lastPathSegment ?: "media"
    }

    /** Keeps read access to a picked document across app restarts. */
    fun takePersistableRead(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }
}
