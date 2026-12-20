package com.aiediting.promax2.ai

import android.util.Base64
import com.aiediting.promax2.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Image-to-Video through the fal.ai queue protocol:
 *   1. POST  {base}/{model}                      -> { request_id, status_url, response_url }
 *   2. GET   status_url   (poll)                 -> { status: IN_QUEUE | IN_PROGRESS | COMPLETED }
 *   3. GET   response_url                        -> { video: { url } }
 *   4. GET   video.url                           -> mp4 bytes
 * Base URL, model path and key come from [SettingsStore], so any fal-hosted image-to-video
 * model can be used without code changes.
 */
class ImageToVideoClient(private val settings: SettingsStore) {

    class ApiException(message: String) : Exception(message)

    val isConfigured: Boolean get() = settings.i2vKey.isNotBlank()

    /**
     * @param imageJpeg a JPEG file (already EXIF-rotated and size-capped)
     * @return a downloaded .mp4 inside [outDir]
     */
    suspend fun generate(
        imageJpeg: File,
        prompt: String,
        outDir: File,
        onStatus: (String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!isConfigured) throw ApiException("Add your image-to-video API key in Me > AI Settings first.")

        val base = settings.i2vBaseUrl
        val model = settings.i2vModel
        val auth = "Key ${settings.i2vKey}"

        onStatus("Uploading photo…")
        val dataUri = "data:image/jpeg;base64," +
            Base64.encodeToString(imageJpeg.readBytes(), Base64.NO_WRAP)
        val body = JSONObject()
            .put("image_url", dataUri)
            .put("prompt", prompt.ifBlank { "subtle natural motion, cinematic, camera slowly pushes in" })
            .toString()

        val submit = JSONObject(request("POST", "$base/$model", auth, body))
        val requestId = submit.optString("request_id")
        if (requestId.isEmpty()) throw ApiException("The API did not return a request id: ${submit.toString().take(300)}")
        val statusUrl = submit.optString("status_url").ifEmpty { "$base/$model/requests/$requestId/status" }
        val resultUrl = submit.optString("response_url").ifEmpty { "$base/$model/requests/$requestId" }

        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            coroutineContext.ensureActive()
            if (System.currentTimeMillis() > deadline) throw ApiException("Timed out waiting for the video.")
            val status = JSONObject(request("GET", statusUrl, auth, null))
            when (val s = status.optString("status")) {
                "COMPLETED" -> break
                "FAILED", "ERROR" -> throw ApiException("Generation failed: ${status.toString().take(300)}")
                else -> onStatus(
                    if (s == "IN_QUEUE") "In queue…" else "AI is animating your photo…"
                )
            }
            delay(POLL_MS)
        }

        onStatus("Downloading video…")
        val result = JSONObject(request("GET", resultUrl, auth, null))
        val videoUrl = result.optJSONObject("video")?.optString("url").orEmpty()
            .ifEmpty { findMp4Url(result) ?: "" }
        if (videoUrl.isEmpty()) throw ApiException("No video URL in response: ${result.toString().take(300)}")

        outDir.mkdirs()
        val out = File(outDir, "ai_${System.nanoTime()}.mp4")
        download(videoUrl, out)
        out
    }

    private fun request(method: String, url: String, auth: String, body: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.setRequestProperty("Authorization", auth)
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ApiException("HTTP $code: ${text.take(300)}")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, out: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            if (conn.responseCode !in 200..299) throw ApiException("Download failed: HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
    }

    /** Some models nest the video elsewhere; take the first string that looks like an mp4 link. */
    private fun findMp4Url(node: Any?): String? = when (node) {
        is String -> node.takeIf { it.startsWith("http") && it.substringBefore('?').endsWith(".mp4") }
        is JSONObject -> node.keys().asSequence().mapNotNull { findMp4Url(node.opt(it)) }.firstOrNull()
        is JSONArray -> (0 until node.length()).asSequence().mapNotNull { findMp4Url(node.opt(it)) }.firstOrNull()
        else -> null
    }

    private companion object {
        const val POLL_MS = 3_000L
        const val TIMEOUT_MS = 10 * 60 * 1000L
    }
}
