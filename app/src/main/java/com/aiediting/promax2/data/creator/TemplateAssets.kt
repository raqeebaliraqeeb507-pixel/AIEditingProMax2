package com.aiediting.promax2.data.creator

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.aiediting.promax2.data.AudioClip
import com.aiediting.promax2.data.Project
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Gives a template-built project its background track.
 * 1. If the template has an [Template.audioUrl], it is downloaded once and cached.
 * 2. Otherwise (or if the download fails) a beat track at the template's BPM is synthesized with FFmpeg.
 */
object TemplateAssets {

    class Result(val project: Project, val note: String?)

    suspend fun addMusic(context: Context, t: Template, p: Project, onStatus: (String) -> Unit): Result =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "template_audio").apply { mkdirs() }
            val needSec = (p.videoDurationMs / 1000.0 + 1.0).coerceAtLeast(2.0)
            var note: String? = null
            var file: File? = null

            if (!t.audioUrl.isNullOrBlank()) {
                onStatus("Downloading music…")
                file = runCatching { download(t.audioUrl, File(dir, "dl_${t.id}.audio")) }.getOrNull()
                if (file == null) note = "Template music couldn't be downloaded; used a generated beat instead."
            }
            if (file == null) {
                onStatus("Generating beat track…")
                file = synthBeat(File(dir, "beat_${t.bpm}_${needSec.toInt() + 1}.wav"), t.bpm, needSec.toInt() + 1)
            }
            if (file == null) return@withContext Result(p, "Couldn't create a music track; rendered without music.")

            val durMs = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(file.absolutePath)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                } finally { runCatching { r.release() } }
            }.getOrDefault(0L)
            if (durMs <= 0L) return@withContext Result(p, "Music track was unreadable; rendered without music.")

            val take = minOf(durMs, p.videoDurationMs)
            val clip = AudioClip(
                uri = Uri.fromFile(file).toString(), name = "Template music",
                startMs = 0L, sourceDurationMs = durMs, trimStartMs = 0L, trimEndMs = take
            )
            Result(p.copy(audioClips = listOf(clip)), note)
        }

    private fun download(url: String, out: File): File? {
        if (out.exists() && out.length() > 10_000) return out
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            if (c.responseCode !in 200..299) return null
            c.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            return if (out.length() > 10_000) out else null
        } finally {
            c.disconnect()
        }
    }

    /** Kick drum on every beat, off-beat hi-hat, and a soft bass note. */
    private fun synthBeat(out: File, bpm: Int, seconds: Int): File? {
        if (out.exists() && out.length() > 10_000) return out
        val period = String.format(Locale.US, "%.4f", 60.0 / bpm.coerceIn(60, 200))
        val half = String.format(Locale.US, "%.4f", 30.0 / bpm.coerceIn(60, 200))
        val expr = "0.75*sin(2*PI*(48+120*exp(-30*mod(t,$period)))*t)*exp(-7*mod(t,$period))" +
            "+0.10*(2*random(0)-1)*exp(-50*mod(t+$half,$period))" +
            "+0.10*sin(2*PI*98*t)*exp(-1.5*mod(t,${period}*2))"
        val s = FFmpegKit.executeWithArguments(
            arrayOf(
                "-y", "-f", "lavfi", "-i", "aevalsrc='$expr':s=44100:d=$seconds",
                "-c:a", "pcm_s16le", out.absolutePath
            )
        )
        return if (ReturnCode.isSuccess(s.returnCode) && out.exists() && out.length() > 10_000) out
        else { out.delete(); null }
    }
}
