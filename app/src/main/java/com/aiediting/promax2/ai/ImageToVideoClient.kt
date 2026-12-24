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

    /** [maxClip] is the longest single request, in seconds. */
    enum class Provider(val label: String, val maxClip: Int, val defaultModel: String) {
        GEMINI("Gemini", MAX_CLIP, ""),
        KLING("Kling", 10, "kling-v2-6"),
        RUNWAY("Runway", 10, "gen4.5"),
        CUSTOM("Custom", 10, "")
    }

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
        onStatus: (String) -> Unit = {},
        provider: Provider = Provider.GEMINI,
        model: String = "",
        endpoint: String = ""
    ): File = withContext(Dispatchers.IO) {
        requireKey(apiKey)
        if (provider == Provider.CUSTOM && !endpoint.startsWith("https://")) {
            throw ApiException("Custom endpoint کا https:// پتہ درج کریں۔")
        }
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
        val parts = generateSequence(seconds) { (it - provider.maxClip).takeIf { rest -> rest > 0 } }
            .map { minOf(it, provider.maxClip) }.toList()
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
                val text = "$lead One continuous shot, no cuts, same camera and speed. $englishPrompt$voice"
                when (provider) {
                    Provider.GEMINI -> render(apiKey, start, text, length, landscape, clip)
                    else -> renderTask(provider, apiKey, model, endpoint, start, text, length, landscape, clip)
                }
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
        if (apiKey.isBlank()) throw ApiException("ویڈیو API key سیٹ نہیں ہے۔ AI Lab میں اپنی key پیسٹ کریں۔")
    }

    /** Kling, Runway and custom endpoints: create a task, poll it, download the clip. */
    private suspend fun renderTask(
        provider: Provider, apiKey: String, model: String, endpoint: String,
        image: File, prompt: String, seconds: Int, landscape: Boolean, out: File
    ) {
        val b64 = Base64.encodeToString(image.readBytes(), Base64.NO_WRAP)
        val auth = mutableMapOf("Authorization" to "Bearer $apiKey")
        val body = JSONObject()
        val url = when (provider) {
            Provider.RUNWAY -> {
                auth["X-Runway-Version"] = "2024-11-06"
                body.put("model", model).put("promptImage", "data:image/jpeg;base64,$b64")
                    .put("promptText", prompt.take(1000)).put("duration", seconds.coerceAtLeast(2))
                    .put("ratio", if (landscape) "1280:720" else "720:1280")
                "https://api.dev.runwayml.com/v1/image_to_video"
            }
            Provider.KLING -> {
                body.put("model_name", model).put("image", b64).put("prompt", prompt.take(2500))
                    .put("duration", if (seconds <= 5) "5" else "10")
                "https://api-singapore.klingai.com/v1/videos/image2video"
            }
            else -> {
                body.put("model", model).put("image", b64).put("prompt", prompt).put("duration", seconds)
                endpoint
            }
        }
        var reply = JSONObject(call(url, auth, body))
        val poll = when (provider) {
            Provider.RUNWAY -> "https://api.dev.runwayml.com/v1/tasks/" + reply.getString("id")
            Provider.KLING -> url + "/" + (reply.optJSONObject("data")?.optString("task_id")
                ?.takeIf { it.isNotEmpty() } ?: throw ApiException(reply.optString("message", "Kling error")))
            else -> reply.optString("status_url")
        }
        var video = reply.optString("video_url")
        var tries = 0
        while (video.isEmpty()) {
            if (poll.isEmpty() || ++tries > 180) throw ApiException("ویڈیو تیار نہیں ہو سکی۔")
            // Never send the key to a different host.
            if (URL(poll).protocol != "https" || URL(poll).host != URL(url).host) throw ApiException("غیر محفوظ status_url۔")
            delay(5000)
            reply = JSONObject(call(poll, auth))
            val data = reply.optJSONObject("data") ?: reply
            val state = data.optString("task_status", data.optString("status")).lowercase()
            if (state == "failed" || state == "cancelled") throw ApiException("API نے کلپ مسترد کر دیا۔")
            video = when (provider) {
                Provider.RUNWAY -> reply.optJSONArray("output")?.optString(0).orEmpty()
                Provider.KLING -> data.optJSONObject("task_result")?.optJSONArray("videos")
                    ?.optJSONObject(0)?.optString("url").orEmpty()
                else -> reply.optString("video_url")
            }
        }
        if (!video.startsWith("https://")) throw ApiException("غیر محفوظ ویڈیو لنک۔")
        val partial = File(out.path + ".part")
        http(video, emptyMap(), null) { c -> partial.outputStream().use { c.inputStream.copyTo(it) } }
        check(partial.renameTo(out)) { "ویڈیو محفوظ نہیں ہو سکی۔" }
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
            http(uri, mapOf("x-goog-api-key" to apiKey), null) { c -> partial.outputStream().use { c.inputStream.copyTo(it) } }
        }
        check(partial.renameTo(out)) { "ویڈیو محفوظ نہیں ہو سکی۔" }
    }

    private suspend fun request(url: String, apiKey: String, body: JSONObject? = null): String =
        call(url, mapOf("x-goog-api-key" to apiKey), body)

    private suspend fun call(url: String, headers: Map<String, String>, body: JSONObject? = null): String =
        http(url, headers, body) { c -> c.inputStream.bufferedReader().readText() }

    /** One HTTP call. Cancelling the coroutine disconnects the socket. */
    private suspend fun <T> http(url: String, headers: Map<String, String>, body: JSONObject?, read: (HttpURLConnection) -> T): T =
        coroutineScope {
            val c = URL(url).openConnection() as HttpURLConnection
            val watcher = launch { try { awaitCancellation() } finally { c.disconnect() } }
            try {
                withContext(Dispatchers.IO) {
                    c.connectTimeout = 30_000
                    c.readTimeout = 600_000
                    headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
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

    /** Normalises clips one at a time (low memory), then concatenates without re-encoding video. */
    private suspend fun join(clips: List<File>, speech: File?, seconds: Int, landscape: Boolean, out: File) {
        val (w, h) = if (landscape) 1280 to 720 else 720 to 1280
        var codec = listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20")
        val parts = clips.mapIndexed { i, clip ->
            val part = File(out.parentFile, "norm_$i.mp4")
            // Each later clip starts on the previous clip's last frame, so drop its first frame.
            val vf = (if (i > 0) "trim=start_frame=1,setpts=PTS-STARTPTS," else "") +
                "scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=24,format=yuv420p"
            suspend fun encode(silent: Boolean) {
                val input = listOf("-y", "-i", clip.absolutePath) +
                    if (silent) listOf("-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo") else emptyList()
                ffmpeg(input + listOf("-map", "0:v:0", "-map", if (silent) "1:a" else "0:a:0", "-vf", vf) +
                    codec + listOf("-c:a", "aac", "-ar", "44100", "-ac", "2", "-shortest", part.absolutePath))
            }
            suspend fun encodeAny() = try { encode(false) } catch (e: ApiException) { encode(true) }
            try {
                encodeAny()
            } catch (e: ApiException) {
                if (i > 0) throw e // one codec for every part
                codec = listOf("-c:v", "mpeg4", "-q:v", "3")
                encodeAny()
            }
            part
        }
        val list = File(out.parentFile, "concat.txt")
        list.writeText(parts.joinToString("\n") { "file '${it.absolutePath}'" })
        val voice = speech?.let { listOf("-i", it.absolutePath) } ?: emptyList()
        val audio = if (speech == null) listOf("-map", "0:a") else listOf("-map", "1:a", "-af", "apad")
        ffmpeg(listOf("-y", "-f", "concat", "-safe", "0", "-i", list.absolutePath) + voice + listOf("-map", "0:v") + audio +
            listOf("-c:v", "copy", "-c:a", "aac", "-t", seconds.toString(), "-movflags", "+faststart", out.absolutePath))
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
        val DURATIONS = listOf(5, 15, 30, 60, 120, 300, 600)
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val TEXT_MODEL = "gemini-3.5-flash-lite"
        private const val VIDEO_MODEL = "gemini-omni-1.2-flash"
    }
}
