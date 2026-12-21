package com.aiediting.promax2.ai

import android.content.Context
import android.net.Uri
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.SettingsStore
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Auto Captions: extracts each video clip's audio with FFmpeg, sends it to a Whisper-compatible
 * `/v1/audio/transcriptions` endpoint, and turns the returned segments into text overlays
 * placed on the timeline.
 */
class CaptionService(context: Context, private val settings: SettingsStore) {

    private val context = context.applicationContext

    class CaptionException(message: String) : Exception(message)

    suspend fun generate(
        project: Project,
        preset: CaptionPreset = CaptionPreset.ENGLISH,
        style: CaptionStyle = CaptionStyle.POP,
        onStatus: (String) -> Unit
    ): List<OverlayClip> =
        withContext(Dispatchers.IO) {
            if (settings.sttKey.isBlank()) {
                throw CaptionException("Add your speech-to-text API key in Me > AI Settings first.")
            }
            val work = File(context.cacheDir, "captions_${System.currentTimeMillis()}").apply { mkdirs() }
            val result = mutableListOf<OverlayClip>()
            try {
                var offsetMs = 0L
                val clips = project.videoClips
                clips.forEachIndexed { i, clip ->
                    val clipOffset = offsetMs
                    offsetMs += clip.durationMs
                    if (clip.isImage) return@forEachIndexed

                    onStatus("Extracting audio ${i + 1}/${clips.size}…")
                    val mp3 = File(work, "audio_$i.mp3")
                    val src = FFmpegKitConfig.getSafParameterForRead(context, Uri.parse(clip.uri))
                        ?: throw CaptionException("Cannot read ${clip.name}")
                    val session = FFmpegKit.executeWithArguments(
                        arrayOf(
                            "-y",
                            "-ss", sec(clip.trimStartMs), "-t", sec(clip.sourceSpanMs),
                            "-i", src, "-vn", "-ac", "1", "-ar", "16000", "-b:a", "48k",
                            mp3.absolutePath
                        )
                    )
                    if (!ReturnCode.isSuccess(session.returnCode) || !mp3.exists() || mp3.length() == 0L) {
                        return@forEachIndexed // clip without an audio stream
                    }
                    if (mp3.length() > MAX_UPLOAD_BYTES) {
                        throw CaptionException("Audio from ${clip.name} is larger than 24 MB; split the clip first.")
                    }

                    onStatus("Transcribing ${i + 1}/${clips.size}…")
                    val json = transcribe(mp3, preset.language)
                    val segments = json.optJSONArray("segments") ?: return@forEachIndexed
                    for (s in 0 until segments.length()) {
                        val seg = segments.getJSONObject(s)
                        var text = seg.optString("text").trim()
                        if (preset.roman) text = UrduRoman.convert(text)
                        if (text.isEmpty()) continue
                        val startMs = clipOffset + (seg.optDouble("start") * 1000 / clip.speed).toLong()
                        val endMs = clipOffset + (seg.optDouble("end") * 1000 / clip.speed).toLong()
                        if (endMs - startMs < 200) continue
                        result += OverlayClip(
                            kind = OverlayKind.TEXT,
                            label = wrap(text),
                            startMs = startMs,
                            durationMs = endMs - startMs,
                            posX = 0.5f,
                            posY = 0.78f,
                            style = style.style,
                            font = preset.font
                            )
                    }
                }
            } finally {
                work.deleteRecursively()
            }
            result
        }

    private fun sec(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)

    /** Wraps long caption lines so they fit the frame. */
    private fun wrap(text: String, maxChars: Int = 28): String {
        val lines = mutableListOf<String>()
        var line = StringBuilder()
        for (word in text.split(" ")) {
            if (line.isNotEmpty() && line.length + 1 + word.length > maxChars) {
                lines += line.toString(); line = StringBuilder()
            }
            if (line.isNotEmpty()) line.append(' ')
            line.append(word)
        }
        if (line.isNotEmpty()) lines += line.toString()
        return lines.joinToString("\n")
    }

    private fun transcribe(file: File, language: String): JSONObject {
        val boundary = "----AIEdit${System.nanoTime()}"
        val conn = URL("${settings.sttBaseUrl}/v1/audio/transcriptions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 300_000
            conn.setRequestProperty("Authorization", "Bearer ${settings.sttKey}")
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setChunkedStreamingMode(64 * 1024)

            conn.outputStream.use { out ->
                fun field(name: String, value: String) {
                    out.write(
                        ("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                            .toByteArray()
                    )
                }
                field("model", settings.sttModel)
                field("response_format", "verbose_json")
                field("language", language)
                out.write(
                    ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; " +
                        "filename=\"audio.mp3\"\r\nContent-Type: audio/mpeg\r\n\r\n").toByteArray()
                )
                file.inputStream().use { it.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw CaptionException("Transcription API error HTTP $code: ${text.take(300)}")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val MAX_UPLOAD_BYTES = 24L * 1024 * 1024
    }
}
