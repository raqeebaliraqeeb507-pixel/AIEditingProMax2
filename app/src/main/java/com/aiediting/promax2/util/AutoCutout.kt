package com.aiediting.promax2.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.aiediting.promax2.data.Cutout
import com.aiediting.promax2.data.newId
import com.aiediting.promax2.export.ExportEngine
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/** Offline person cutout (ML Kit Selfie Segmentation) plus the frame rendering used by preview and export. */
object AutoCutout {
    const val FPS = 15

    private fun name(prefix: String, n: Int, ext: String = "jpg") = String.format(Locale.US, "%s_%05d.%s", prefix, n, ext)

    fun count(dir: String): Int = File(dir).list()?.count { it.startsWith("m_") } ?: 0

    fun covers(c: Cutout, fromMs: Long, toMs: Long) = count(c.dir) > 0 && c.startMs <= fromMs && c.endMs >= toMs - 100

    fun frameAt(c: Cutout, sourceMs: Long, count: Int): Int =
        ((sourceMs - c.startMs) * FPS / 1000 + 1).toInt().coerceIn(1, maxOf(1, count))

    private fun save(b: Bitmap, f: File, png: Boolean = false) = f.outputStream().use {
        b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
    }

    private suspend fun extract(c: Context, uri: Uri, fromMs: Long, toMs: Long, dir: File, progress: (Float) -> Unit) =
        suspendCancellableCoroutine { cont ->
            val input = if (uri.scheme == "file") uri.path!! else FFmpegKitConfig.getSafParameterForRead(c, uri)
            fun sec(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)
            val args = arrayOf(
                "-y", "-ss", sec(fromMs), "-t", sec(toMs - fromMs), "-i", input,
                "-vf", "fps=$FPS,scale='if(gt(iw,ih),640,-2)':'if(gt(iw,ih),-2,640)'", "-q:v", "4",
                File(dir, "s_%05d.jpg").absolutePath
            )
            val session = FFmpegKit.executeWithArgumentsAsync(args,
                { s -> if (cont.isActive) cont.resume(ReturnCode.isSuccess(s.returnCode)) },
                null,
                { st -> progress((st.time.toFloat() / (toMs - fromMs)).coerceIn(0f, 1f)) })
            cont.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }

    /** Returns the frame folder. Call on a background dispatcher; cancel the coroutine to stop. */
    suspend fun process(
        context: Context, uri: Uri, isImage: Boolean, fromMs: Long, toMs: Long, progress: (Float, String) -> Unit
    ): File {
        val dir = File(context.filesDir, "derived/cutout_${newId()}").apply { mkdirs() }
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(if (isImage) SelfieSegmenterOptions.SINGLE_IMAGE_MODE else SelfieSegmenterOptions.STREAM_MODE)
                .build()
        )
        var done = false
        try {
            progress(0f, "Reading frames…")
            if (isImage) ExportEngine(context).prepareImage(uri, dir, name("s", 1).removeSuffix(".jpg"), 640)
            else check(extract(context, uri, fromMs, toMs, dir) { progress(it * 0.15f, "Reading frames…") })
            val frames = dir.listFiles().orEmpty().filter { it.name.startsWith("s_") }.sortedBy { it.name }
            check(frames.isNotEmpty())
            frames.forEachIndexed { i, f ->
                coroutineContext.ensureActive()
                val src = BitmapFactory.decodeFile(f.absolutePath)
                val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(src, 0)))
                val buf = mask.buffer.apply { rewind() }
                val px = IntArray(mask.width * mask.height) {
                    val v = (buf.float * 255).toInt().coerceIn(0, 255)
                    Color.rgb(v, v, v)
                }
                save(Bitmap.createBitmap(px, mask.width, mask.height, Bitmap.Config.ARGB_8888), File(dir, name("m", i + 1)))
                progress(0.15f + 0.85f * (i + 1) / frames.size, "Removing background…")
            }
            done = true
            return dir
        } finally {
            segmenter.close()
            if (!done) dir.deleteRecursively()
        }
    }

    /** Separable sliding-window blur (max = false) or dilation (max = true). */
    private fun pass(a: IntArray, w: Int, h: Int, r: Int, max: Boolean): IntArray {
        if (r <= 0) return a
        fun line(src: IntArray, dst: IntArray, start: Int, step: Int, n: Int) {
            for (i in 0 until n) {
                var acc = 0
                for (k in -r..r) {
                    val v = src[start + (i + k).coerceIn(0, n - 1) * step]
                    acc = if (max) maxOf(acc, v) else acc + v
                }
                dst[start + i * step] = if (max) acc else acc / (2 * r + 1)
            }
        }
        val t = IntArray(a.size)
        val out = IntArray(a.size)
        for (y in 0 until h) line(a, t, y * w, 1, w)
        for (x in 0 until w) line(t, out, x, w, h)
        return out
    }

    private class Mask(val a: IntArray, val w: Int, val h: Int)

    private fun mask(dir: String, n: Int, feather: Float): Mask {
        val b = BitmapFactory.decodeFile(File(dir, name("m", n)).absolutePath)
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in px.indices) px[i] = px[i] and 0xFF
        return Mask(pass(px, b.width, b.height, (feather * 10).toInt(), false), b.width, b.height)
    }

    private fun rim(m: Mask, outline: Int): Bitmap {
        val grown = pass(pass(m.a, m.w, m.h, 6, true), m.w, m.h, 3, false)
        val rgb = if (outline == 1) 0x25F4EE else 0xFFFFFF
        val px = IntArray(m.a.size) { ((grown[it] - m.a[it]).coerceIn(0, 255) shl 24) or rgb }
        return Bitmap.createBitmap(px, m.w, m.h, Bitmap.Config.ARGB_8888)
    }

    /** One composited preview frame. [opaque] turns a transparent fill black (main track). */
    fun compose(c: Cutout, n: Int, opaque: Boolean): Bitmap? = runCatching {
        val src = BitmapFactory.decodeFile(File(c.dir, name("s", n)).absolutePath)
        val m = mask(c.dir, n, c.bgFeather)
        val out = Bitmap.createBitmap(m.w, m.h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        when (c.bgFillColor) {
            "transparent" -> if (opaque) canvas.drawColor(Color.BLACK)
            "blur" -> {
                val tiny = Bitmap.createScaledBitmap(src, maxOf(1, m.w / 24), maxOf(1, m.h / 24), true)
                canvas.drawBitmap(Bitmap.createScaledBitmap(tiny, m.w, m.h, true), 0f, 0f, smooth)
            }
            else -> canvas.drawColor(Color.parseColor(c.bgFillColor))
        }
        if (c.cutoutOutline != 0) canvas.drawBitmap(rim(m, c.cutoutOutline), 0f, 0f, smooth)
        val scaled = Bitmap.createScaledBitmap(src, m.w, m.h, true)
        val px = IntArray(m.a.size)
        scaled.getPixels(px, 0, m.w, 0, 0, m.w, m.h)
        for (i in px.indices) px[i] = (px[i] and 0xFFFFFF) or (m.a[i] shl 24)
        canvas.drawBitmap(Bitmap.createBitmap(px, m.w, m.h, Bitmap.Config.ARGB_8888), 0f, 0f, smooth)
        out
    }.getOrNull()

    /** Writes a_ (alpha) and r_ (rim) frames for source range [fromMs, toMs], numbered from 1. */
    fun writeExport(c: Cutout, fromMs: Long, toMs: Long, out: File) {
        out.mkdirs()
        val total = count(c.dir)
        check(total > 0) { "Background removal data is missing. Run Remove BG again." }
        val first = frameAt(c, fromMs, total)
        for (n in first..frameAt(c, toMs, total)) {
            val m = mask(c.dir, n, c.bgFeather)
            val gray = IntArray(m.a.size) { Color.rgb(m.a[it], m.a[it], m.a[it]) }
            save(Bitmap.createBitmap(gray, m.w, m.h, Bitmap.Config.ARGB_8888), File(out, name("a", n - first + 1)))
            if (c.cutoutOutline != 0) save(rim(m, c.cutoutOutline), File(out, name("r", n - first + 1, "png")), true)
        }
    }
}
