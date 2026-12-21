package com.aiediting.promax2.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Photo -> Video, fully on-device: no API key, no network, $0.
 * The prompt is parsed by [MotionSpec.parse] into camera curves, particles and colour grading, and every
 * frame is rendered by [MotionRenderer], then encoded with FFmpeg.
 */
class ImageToVideoClient(@Suppress("unused") private val context: Context) {

    class ApiException(message: String) : Exception(message)

    val isConfigured: Boolean get() = true

    /**
     * @param imageJpeg a JPEG file (already EXIF-rotated and size-capped)
     * @param onFrame a small preview of the frame that was just rendered
     * @param onProgress 0..1 over the whole job
     * @return an .mp4 inside [outDir]
     */
    suspend fun generate(
        imageJpeg: File,
        prompt: String,
        outDir: File,
        onFrame: (Bitmap) -> Unit = {},
        onProgress: (Float) -> Unit = {},
        onStatus: (String) -> Unit = {}
    ): File = withContext(Dispatchers.Default) {
        onStatus("Analyzing photo...")
        onProgress(0f)
        val photo = BitmapFactory.decodeFile(imageJpeg.absolutePath)
            ?: throw ApiException("Couldn't read the photo.")
        val spec = MotionSpec.parse(prompt.ifBlank { "smooth cinematic push-in" })
        val landscape = photo.width > photo.height * 1.1f
        val w = if (landscape) 1280 else 720
        val h = if (landscape) 720 else 1280
        repeat(6) {
            currentCoroutineContext().ensureActive()
            delay(90)
            onProgress((it + 1) * 0.0125f)
        }

        onStatus("Applying motion...")
        val renderer = MotionRenderer(photo, spec, w, h)
        val framesDir = File(outDir, "frames_${System.nanoTime()}").apply { mkdirs() }
        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val total = (DURATION_SEC * FPS).toInt()
        for (i in 0 until total) {
            currentCoroutineContext().ensureActive()
            val sec = i / FPS.toFloat()
            renderer.draw(canvas, i / (total - 1f), sec, fadeIn = true)
            FileOutputStream(File(framesDir, String.format(Locale.US, "f_%04d.jpg", i + 1))).use {
                frame.compress(Bitmap.CompressFormat.JPEG, 92, it)
            }
            if (i % 3 == 0) onFrame(Bitmap.createScaledBitmap(frame, w / 3, h / 3, true))
            onProgress(0.075f + 0.825f * (i + 1) / total)
        }
        frame.recycle()
        photo.recycle()

        onStatus("Rendering video...")
        val out = File(outDir, "photo_video_${System.nanoTime()}.mp4")
        FrameEncoder.encode(framesDir, "f_%04d.jpg", FPS, DURATION_SEC.toDouble(), out) {
            onProgress(0.9f + 0.1f * it)
        }
        framesDir.deleteRecursively()
        onProgress(1f)
        out
    }

    private companion object {
        const val FPS = 30
        const val DURATION_SEC = 5
    }
}
