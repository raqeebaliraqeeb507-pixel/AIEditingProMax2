package com.aiediting.promax2.util

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.aiediting.promax2.data.VideoClip
import android.graphics.RectF
import android.graphics.PointF
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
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

/** Template-matching tracker (mean-removed SAD). Box and result are fractions of the oriented frame. */
object MotionTracker {
    fun frame(context: Context, uri: Uri, sourceMs: Long, rotationDeg: Int, mirror: Boolean): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            oriented(r, sourceMs, rotationDeg, mirror)
        } finally {
            r.release()
        }
    }

    private fun oriented(r: MediaMetadataRetriever, ms: Long, rotationDeg: Int, mirror: Boolean): Bitmap? {
        val b = r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        val m = Matrix().apply {
            if (mirror) postScale(-1f, 1f)
            postRotate(rotationDeg.toFloat())
        }
        val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        return Bitmap.createScaledBitmap(t, 320, maxOf(1, 320 * t.height / t.width), true)
    }

    private fun gray(b: Bitmap): IntArray {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in px.indices) px[i] = (Color.red(px[i]) * 3 + Color.green(px[i]) * 6 + Color.blue(px[i])) / 10
        return px
    }

    suspend fun track(
        context: Context, uri: Uri, timesMs: List<Long>, rotationDeg: Int, mirror: Boolean,
        box: RectF, progress: (Float) -> Unit
    ): List<PointF> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val first = checkNotNull(oriented(r, timesMs.first(), rotationDeg, mirror))
            val w = first.width
            val h = first.height
            val bw = (box.width() * w).toInt().coerceIn(8, w)
            val bh = (box.height() * h).toInt().coerceIn(8, h)
            var x = (box.left * w).toInt().coerceIn(0, w - bw)
            var y = (box.top * h).toInt().coerceIn(0, h - bh)
            val step = maxOf(1, maxOf(bw, bh) / 40)
            val xs = (0 until bw step step).toList()
            val ys = (0 until bh step step).toList()
            fun patch(g: IntArray, px: Int, py: Int): IntArray {
                val p = IntArray(xs.size * ys.size)
                var i = 0
                for (dy in ys) for (dx in xs) p[i++] = g[(py + dy) * w + px + dx]
                val mean = p.average().toInt()
                for (k in p.indices) p[k] -= mean
                return p
            }
            var template = patch(gray(first), x, y)
            return timesMs.mapIndexed { n, t ->
                coroutineContext.ensureActive()
                val f = if (n == 0) first else oriented(r, t, rotationDeg, mirror)
                if (n > 0 && f != null && f.width == w && f.height == h) {
                    val g = gray(f)
                    var best = Long.MAX_VALUE
                    var bx = x
                    var by = y
                    for (cy in maxOf(0, y - 32)..minOf(h - bh, y + 32) step 2)
                        for (cx in maxOf(0, x - 32)..minOf(w - bw, x + 32) step 2) {
                            val p = patch(g, cx, cy)
                            var sum = 0L
                            for (k in p.indices) sum += kotlin.math.abs(p[k] - template[k])
                            sum += (kotlin.math.abs(cx - x) + kotlin.math.abs(cy - y)).toLong() * p.size / 16
                            if (sum < best) { best = sum; bx = cx; by = cy }
                        }
                    // A poor match means the subject is hidden: hold the last position.
                    if (best / template.size < 40) {
                        x = bx
                        y = by
                        val now = patch(g, x, y)
                        template = IntArray(now.size) { (template[it] * 9 + now[it]) / 10 }
                    }
                }
                progress((n + 1f) / timesMs.size)
                PointF((x + bw / 2f) / w, (y + bh / 2f) / h)
            }
        } finally {
            r.release()
        }
    }
}

/** Gives every clip a subject mask with a blurred background (reuses an existing mask when it covers the trim). */
object SubjectBlur {
    suspend fun apply(context: Context, clips: List<VideoClip>, progress: (Float, String) -> Unit): List<VideoClip> =
        clips.mapIndexed { i, clip ->
            val old = clip.cutout
            // The user's own Remove BG choice wins.
            if (old.removeBg && old.bgFillColor != "blur") return@mapIndexed clip
            val from = clip.trimStartMs
            val to = clip.trimEndMs
            if (AutoCutout.covers(old, from, if (clip.isImage) from else to)) {
                return@mapIndexed clip.copy(cutout = old.copy(removeBg = true, bgFillColor = "blur"))
            }
            check(clip.isImage || to - from <= 60_000) { "Trim clips to 60 s or less for background blur" }
            val dir = withContext(Dispatchers.Default) {
                AutoCutout.process(context, Uri.parse(clip.uri), clip.isImage, from, to) { p, _ ->
                    progress((i + p) / clips.size, "Blurring background…")
                }
            }
            clip.copy(cutout = old.copy(removeBg = true, bgFillColor = "blur", dir = dir.absolutePath, startMs = from, endMs = to))
        }
}
