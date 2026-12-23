package com.aiediting.promax2.ai
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Photo -> Video with the Gemini API: the prompt is normalised to English, then Gemini Omni renders
 * the clips. There is deliberately no local fallback: any failure is reported to the user.
 */
class ImageToVideoClient(private val context: Context) {
    class ApiException(message: String) : Exception(message)

    /** Returns an English motion prompt that keeps the user's action, camera angle and speed. */
    suspend fun translate(apiKey: String, prompt: String): String {
        requireKey(apiKey)
        val rule = "Rewrite the user's video motion request (Urdu, Roman Urdu or English) as one short, clear " +
            "English prompt. Keep every action, camera angle, direction, speed and order exactly. " +
            "Add nothing and remove nothing. Reply with the prompt only."
        fun parts(text: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))
        val body = JSONObject()
            .put("system_instruction", parts(rule))
            .put("contents", JSONArray().put(parts(prompt)))
        val reply = request("$BASE/models/$TEXT_MODEL:generateContent", apiKey, body)
        val out = JSONObject(reply).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val text = (0 until (out?.length() ?: 0))
            .joinToString("") { out!!.getJSONObject(it).optString("text") }.trim()
        if (text.isEmpty()) throw ApiException("پرامپٹ کا ترجمہ نہیں ہو سکا۔ الفاظ بدل کر دوبارہ کوشش کریں۔")
        return text
    }

    /**
     * Renders [seconds] of video as chained clips. Finished clips stay in [segmentDir], so a retry
     * after a failure does not pay for them again.
     */
    suspend fun generate(
        apiKey: String,
        imageJpeg: File,
        englishPrompt: String,
        spokenText: String,
        seconds: Int,
        segmentDir: File,
        outDir: File,
        onFrame: (Bitmap) -> Unit = {},
        onProgress: (Float) -> Unit = {},
        onStatus: (String) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        requireKey(apiKey)
        var speech: File? = null
        // Speech is made first, so text that does not fit fails before any paid call.
        if (spokenText.isNotBlank()) {
            onStatus("Speaking your words...")
            val raw = File(outDir, "tts_raw.wav")
            synthesize(spokenText, raw)
            val pcm = Wav.readMono(raw)
            if (pcm.size > seconds * Wav.RATE) {
                throw ApiException("بولے جانے والے الفاظ $seconds سیکنڈ سے لمبے ہیں۔ دورانیہ بڑھائیں یا الفاظ کم کریں۔")
            }
            speech = File(outDir, "speech.wav").also { Wav.write(it, pcm) }
        }
        segmentDir.mkdirs()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageJpeg.absolutePath, bounds)
        val landscape = bounds.outWidth > bounds.outHeight * 1.1f
        val parts = generateSequence(seconds) { (it - MAX_CLIP).takeIf { rest -> rest > 0 } }
            .map { minOf(it, MAX_CLIP) }.toList()
        var start = imageJpeg
        val clips = parts.mapIndexed { i, length ->
            currentCoroutineContext().ensureActive()
            onStatus("Generating clip ${i + 1} of ${parts.size}...")
            onProgress(0.9f * i / parts.size)
            val clip = File(segmentDir, "clip_$i.mp4")
            if (clip.length() == 0L) {
                val lead = if (i == 0) "Use this image as the first frame."
                else "Use this image as the first frame and continue the same motion without restarting it."
                val voice = if (speech != null) " The main person talks naturally. No generated dialogue." else ""
                render(apiKey, start, "$lead One continuous shot, no cuts, same camera and speed. $englishPrompt$voice",
                    length, landscape, clip)
            }
            if (i < parts.lastIndex) {
                start = File(outDir, "last_$i.jpg")
                ffmpeg(listOf("-y", "-sseof", "-0.1", "-i", clip.absolutePath, "-frames:v", "1", "-q:v", "2", start.absolutePath))
                BitmapFactory.decodeFile(start.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 })?.let(onFrame)
            }
            clip
        }
        onStatus("Joining clips...")
        onProgress(0.92f)
        val out = File(outDir, "photo_video_${System.nanoTime()}.mp4")
        join(clips, speech, seconds, landscape, out)
        onProgress(1f)
        out
    }

    private fun requireKey(apiKey: String) {
        if (apiKey.isBlank()) throw ApiException("ویڈیو API key سیٹ نہیں ہے۔ AI Settings میں اپنی Gemini API key درج کریں۔")
    }

    private suspend fun render(apiKey: String, image: File, prompt: String, seconds: Int, landscape: Boolean, out: File) {
        val input = JSONArray()
            .put(JSONObject().put("type", "image").put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(image.readBytes(), Base64.NO_WRAP)))
            .put(JSONObject().put("type", "text").put("text", prompt))
        val body = JSONObject().put("model", VIDEO_MODEL).put("input", input)
            .put("response_format", JSONObject().put("type", "video").put("duration", "${seconds}s")
                .put("aspect_ratio", if (landscape) "16:9" else "9:16").put("delivery", "uri"))
            .put("generation_config", JSONObject().put("video_config", JSONObject().put("task", "image_to_video")))
        val reply = JSONObject(request("$BASE/interactions", apiKey, body))
        val steps = reply.optJSONArray("steps") ?: JSONArray()
        var video: JSONObject? = null
        for (i in 0 until steps.length()) {
            val content = steps.getJSONObject(i).optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                content.getJSONObject(j).takeIf { it.optString("type") == "video" }?.let { video = it }
            }
        }
        val v = video ?: throw ApiException("API نے ویڈیو واپس نہیں کی (ممکن ہے تصویر یا پرامپٹ مسترد ہوا ہو)۔")
        val partial = File(out.path + ".part")
        val uri = v.optString("uri")
        if (uri.isEmpty()) {
            partial.writeBytes(Base64.decode(v.getString("data"), Base64.DEFAULT))
        } else {
            val id = uri.substringAfter("files/").substringBefore(":").substringBefore("?")
            var tries = 0
            while (true) {
                val state = JSONObject(request("$BASE/files/$id", apiKey)).optString("state")
                if (state == "ACTIVE") break
                if (state == "FAILED" || ++tries > 120) throw ApiException("ویڈیو تیار نہیں ہو سکی۔ دوبارہ کوشش کریں۔")
                delay(5000)
            }
            http(uri, apiKey, null) { c -> partial.outputStream().use { c.inputStream.copyTo(it) } }
        }
        check(partial.renameTo(out)) { "ویڈیو محفوظ نہیں ہو سکی۔" }
    }

    private suspend fun request(url: String, apiKey: String, body: JSONObject? = null): String =
        http(url, apiKey, body) { c -> c.inputStream.bufferedReader().readText() }

    /** One HTTP call. Cancelling the coroutine disconnects the socket. */
    private suspend fun <T> http(url: String, apiKey: String, body: JSONObject?, read: (HttpURLConnection) -> T): T =
        coroutineScope {
            val c = URL(url).openConnection() as HttpURLConnection
            val watcher = launch { try { awaitCancellation() } finally { c.disconnect() } }
            try {
                withContext(Dispatchers.IO) {
                    c.connectTimeout = 30_000
                    c.readTimeout = 600_000
                    c.setRequestProperty("x-goog-api-key", apiKey)
                    if (body != null) {
                        c.requestMethod = "POST"
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json")
                        c.outputStream.use { it.write(body.toString().toByteArray()) }
                    }
                    val code = c.responseCode
                    if (code !in 200..299) throw httpError(code, c.errorStream?.bufferedReader()?.readText().orEmpty())
                    read(c)
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw ApiException("API سے رابطہ نہیں ہو سکا۔ انٹرنیٹ چیک کر کے دوبارہ کوشش کریں۔")
            } finally {
                watcher.cancel()
                c.disconnect()
            }
        }

    private fun httpError(code: Int, body: String): ApiException {
        val detail = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault("").take(160)
        val message = when {
            code == 401 || code == 403 || "API key" in detail -> "API key درست نہیں یا اسے اجازت نہیں۔ AI Settings میں key چیک کریں۔"
            code == 429 -> "API کی حد یا کریڈٹ ختم ہو گیا ہے۔ بلنگ چیک کریں یا کچھ دیر بعد کوشش کریں۔"
            else -> "ویڈیو API ناکام ہوئی (کوڈ $code)۔"
        }
        return ApiException(if (detail.isEmpty()) message else "$message\n$detail")
    }

    private suspend fun ffmpeg(args: List<String>): Boolean = suspendCancellableCoroutine<Boolean> { cont ->
        val session = FFmpegKit.executeWithArgumentsAsync(args.toTypedArray()) { done ->
            if (cont.isActive) cont.resume(ReturnCode.isSuccess(done.returnCode))
        }
        cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
    }.also { if (!it) throw ApiException("ویڈیو پراسیس نہیں ہو سکی (FFmpeg)۔") }

    private suspend fun join(clips: List<File>, speech: File?, seconds: Int, landscape: Boolean, out: File) {
        val (w, h) = if (landscape) 1280 to 720 else 720 to 1280
        val graph = StringBuilder()
        clips.indices.forEach { i ->
            // Each later clip starts on the previous clip's last frame, so drop its first frame.
            val skip = if (i > 0) "trim=start_frame=1,setpts=PTS-STARTPTS," else ""
            graph.append("[$i:v]${skip}scale=$w:$h:force_original_aspect_ratio=decrease,")
            graph.append("pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=24,format=yuv420p[v$i];")
        }
        clips.indices.forEach { graph.append("[v$it]"); if (speech == null) graph.append("[$it:a]") }
        graph.append("concat=n=${clips.size}:v=1:a=${if (speech == null) 1 else 0}[v]")
        graph.append(if (speech == null) "[a]" else ";[${clips.size}:a]apad[a]")
        val inputs = (clips + listOfNotNull(speech)).flatMap { listOf("-i", it.absolutePath) }
        val common = listOf("-y") + inputs + listOf("-filter_complex", graph.toString(), "-map", "[v]", "-map", "[a]",
            "-c:a", "aac", "-b:a", "128k", "-t", String.format(Locale.US, "%d", seconds), "-movflags", "+faststart")
        try {
            ffmpeg(common + listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", out.absolutePath))
        } catch (e: ApiException) {
            ffmpeg(common + listOf("-c:v", "mpeg4", "-q:v", "3", out.absolutePath))
        }
    }

/** On-device TextToSpeech. The text is passed through untouched. */
private suspend fun synthesize(text: String, out: File) = withContext(Dispatchers.Main) {
    if (text.length > MAX_SPOKEN_CHARS) throw ApiException("Spoken words are limited to $MAX_SPOKEN_CHARS characters.")
    var engine: TextToSpeech? = null
    try {
        suspendCancellableCoroutine<Unit> { cont ->
            fun fail(message: String) {
                if (cont.isActive) cont.resumeWithException(ApiException(message))
            }
            engine = TextToSpeech(context) { status ->
                Handler(Looper.getMainLooper()).post {
                    val tts = engine
                    if (status != TextToSpeech.SUCCESS || tts == null) {
                        fail("No text-to-speech engine is available.")
                        return@post
                    }
                    val urdu = text.any { it in '\u0600'..'\u06FF' }
                    val locale = if (urdu) Locale("ur", "PK") else Locale.getDefault()
                    if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE &&
                        (urdu || tts.setLanguage(Locale.US) < TextToSpeech.LANG_AVAILABLE)
                    ) {
                        fail("Install the offline voice for this language in your phone's text-to-speech settings.")
                        return@post
                    }
                    if (tts.voice?.isNetworkConnectionRequired == true) {
                        val language = tts.voice?.locale?.language
                        val offline = tts.voices?.firstOrNull {
                            !it.isNetworkConnectionRequired && it.locale.language == language &&
                                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                        }
                        if (offline == null) {
                            fail("Download an offline voice in your phone's text-to-speech settings.")
                            return@post
                        }
                        tts.voice = offline
                    }
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) = fail("Speech synthesis failed.")
                    })
                    if (tts.synthesizeToFile(text, null, out, "speech") != TextToSpeech.SUCCESS) {
                        fail("Speech synthesis failed.")
                    }
                }
            }
        }
    } finally {
        engine?.stop()
        engine?.shutdown()
    }
}
    companion object {
        const val MAX_SPOKEN_CHARS = 1000
        const val MAX_CLIP = 15
        val DURATIONS = listOf(5, 10, 15, 30, 45)
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val TEXT_MODEL = "gemini-3.5-flash-lite"
        private const val VIDEO_MODEL = "gemini-omni-1.2-flash"
    }
}
