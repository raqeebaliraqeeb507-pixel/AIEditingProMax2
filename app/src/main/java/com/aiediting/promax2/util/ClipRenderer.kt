package com.aiediting.promax2.util

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.newId
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.util.Locale

object ClipRenderer {
    private fun dir(c: Context) = File(c.filesDir, "derived").apply { mkdirs() }
    private fun sec(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)
    private fun input(c: Context, u: Uri) =
        if (u.scheme == "file") u.path!! else FFmpegKitConfig.getSafParameterForRead(c, u)

    private fun run(args: List<String>) =
        ReturnCode.isSuccess(FFmpegKit.executeWithArguments(args.toTypedArray()).returnCode)

    private fun hasAudio(c: Context, u: Uri): Boolean {
        val e = MediaExtractor()
        return try {
            e.setDataSource(c, u, null)
            (0 until e.trackCount).any { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } finally { e.release() }
    }

    /** Reverses in 2 s chunks so FFmpeg never buffers the whole clip. Call on Dispatchers.IO. */
    fun reverse(c: Context, clip: VideoClip): File {
        val uri = Uri.parse(clip.uri)
        val work = File(c.cacheDir, "rev_${newId()}").apply { mkdirs() }
        try {
            val audio = hasAudio(c, uri)
            var codec = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20")
            val parts = mutableListOf<File>()
            var start = clip.trimStartMs
            while (clip.trimEndMs - start >= 50) {
                val part = File(work, "${parts.size}.mkv")
                fun args() = buildList {
                    addAll(listOf("-y", "-ss", sec(start), "-t", sec(minOf(2000L, clip.trimEndMs - start)), "-i", input(c, uri)))
                    addAll(listOf("-vf", "scale='if(gt(iw,ih),2*trunc(min(1280,iw)/2),-2)':'if(gt(iw,ih),-2,2*trunc(min(1280,ih)/2))',fps=30,format=yuv420p,reverse"))
                    if (audio) addAll(listOf("-af", "areverse", "-c:a", "pcm_s16le")) else add("-an")
                    addAll(codec)
                    add(part.absolutePath)
                }
                if (!run(args())) {
                    check(parts.isEmpty()) { "Reverse failed" }
                    codec = listOf("-c:v", "mpeg4", "-q:v", "3")
                    check(run(args())) { "Reverse failed" }
                }
                parts += part
                start += 2000
            }
            val list = File(work, "list.txt")
            list.writeText(parts.reversed().joinToString("\n") { "file '${it.absolutePath}'" })
            val out = File(dir(c), "rev_${newId()}.mp4")
            check(run(listOf("-y", "-f", "concat", "-safe", "0", "-i", list.absolutePath,
                "-c:v", "copy", "-c:a", "aac", out.absolutePath))) { "Reverse failed" }
            return out
        } finally { work.deleteRecursively() }
    }

    fun freezeFrame(c: Context, clip: VideoClip, sourceMs: Long): File {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(c, Uri.parse(clip.uri))
            val bmp = checkNotNull(r.getFrameAtTime(sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
            val out = File(dir(c), "freeze_${newId()}.jpg")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            return out
        } finally { r.release() }
    }
}
