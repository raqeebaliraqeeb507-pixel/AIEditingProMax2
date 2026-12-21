package com.aiediting.promax2.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.export.ExportEngine
import com.arthenica.ffmpegkit.FFmpegKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class SteeringParams(
    val holdSec: Float = 1.8f,
    val spinSec: Float = 0.7f,
    val turns: Int = 1,
    val clockwise: Boolean = true,
    /** Number of sub-frames averaged for motion blur (odd, 3..11). */
    val blurFrames: Int = 7,
    val aspect: AspectRatio = AspectRatio.PORTRAIT,
    val resolution: ExportResolution = ExportResolution.P720
)

/**
 * "Steering wheel" transition inside a deep-black (#050505) car interior.
 * The photo sits in the windshield, spins like a wheel (accelerating, with real motion blur from
 * averaged sub-frames), and a steering wheel at the bottom turns in sync: it follows the subject's
 * tilt exactly during spins and turns 5x the subject's sway while the photo holds.
 * Fully on-device (Canvas frames + FFmpeg encode): no API key, no cost.
 */
class SteeringWheelEngine(context: Context) {

    private val context = context.applicationContext
    private val exporter = ExportEngine(context)

    fun cancel() {
        FFmpegKit.cancel()
    }

    /** A photo for one segment; [motionPrompt] (optional) animates it with [MotionSpec]. */
    class Source(val photo: Uri, val motionPrompt: String? = null)

    suspend fun render(
        sources: List<Source>,
        p: SteeringParams,
        onFrame: (Bitmap) -> Unit = {},
        onStatus: (String) -> Unit = {},
        onProgress: (Float) -> Unit
    ): Result<Uri> = withContext(Dispatchers.Default) {
        runCatching {
            require(sources.size in 1..2) { "Pick one or two photos." }
            val work = File(context.cacheDir, "steer_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                onStatus("Analyzing photo...")
                onProgress(0f)
                val (w, h) = p.resolution.outputSize(p.aspect)
                val portrait = p.aspect == AspectRatio.PORTRAIT
                val boxW = (if (portrait) w * 0.84f else w * 0.5f).toInt()
                val boxH = (if (portrait) h * 0.52f else h * 0.58f).toInt()
                val subjCx = w / 2f
                val subjCy = if (portrait) h * 0.36f else h * 0.40f
                val wheelR = min(w * 0.40f, h * 0.24f)
                val wheelCx = w / 2f
                val wheelCy = h * 0.90f

                // Per-source subject renderers.
                val renderers = sources.mapIndexed { i, src ->
                    val img = withContext(Dispatchers.IO) {
                        exporter.prepareImage(src.photo, work, "photo_$i", maxOf(boxW, boxH))
                    }
                    val bmp = BitmapFactory.decodeFile(img.absolutePath)
                        ?: throw IllegalStateException("Couldn't read photo ${i + 1}")
                    val spec = src.motionPrompt?.let { MotionSpec.parse(it) } ?: MotionSpec.STATIC
                    MotionRenderer(bmp, spec, boxW, boxH, seed = 31L + i)
                }
                repeat(5) {
                    currentCoroutineContext().ensureActive()
                    delay(90)
                    onProgress((it + 1) * 0.012f)
                }

                // (spinIn, spinOut) per segment.
                val flags = if (sources.size == 1) listOf(true to true) else listOf(false to true, true to false)
                val lens = flags.map { (si, so) -> (if (si) p.spinSec else 0f) + p.holdSec + (if (so) p.spinSec else 0f) }
                val totalSec = lens.sum().toDouble()
                val total = ceil(totalSec * FPS).toInt().coerceAtLeast(2)

                val interior = buildInterior(w, h, wheelCx, wheelCy)
                val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val tmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val subject = Bitmap.createBitmap(boxW, boxH, Bitmap.Config.ARGB_8888)
                val fCanvas = Canvas(frame)
                val tCanvas = Canvas(tmp)
                val sCanvas = Canvas(subject)
                val accPaint = Paint(Paint.FILTER_BITMAP_FLAG)
                val framesDir = File(work, "frames").apply { mkdirs() }
                val wheel = WheelPainter()

                fun drawScene(c: Canvas, seg: Int, t: Double) {
                    val (si, so) = flags[seg]
                    val a = tilt(p, si, so, t)
                    val inHold = isHold(p, si, so, t)
                    val wheelAng = if (inHold) a * 5.0 else a
                    c.drawBitmap(interior, 0f, 0f, null)

                    // Subject (photo, optionally motion-animated), tilted with the wheel.
                    val segLen = lens[seg]
                    sCanvas.drawColor(Color.BLACK)
                    renderers[seg].draw(sCanvas, (t / segLen).toFloat().coerceIn(0f, 1f), t.toFloat())
                    c.save()
                    c.translate(subjCx, subjCy)
                    c.rotate(Math.toDegrees(a).toFloat())
                    c.translate(-boxW / 2f, -boxH / 2f)
                    val r = RectF(0f, 0f, boxW.toFloat(), boxH.toFloat())
                    c.save()
                    val clip = Path().apply { addRoundRect(r, boxW * 0.035f, boxW * 0.035f, Path.Direction.CW) }
                    c.clipPath(clip)
                    c.drawBitmap(subject, 0f, 0f, accPaint)
                    c.restore()
                    wheel.frame.color = 0x5525F4EE
                    c.drawRoundRect(r, boxW * 0.035f, boxW * 0.035f, wheel.frame)
                    c.restore()

                    wheel.draw(c, wheelCx, wheelCy, wheelR, wheelAng)
                }

                onStatus("Applying motion...")
                for (f in 0 until total) {
                    currentCoroutineContext().ensureActive()
                    val tAll = f / FPS.toDouble()
                    var seg = 0
                    var start = 0.0
                    while (seg < lens.lastIndex && tAll >= start + lens[seg]) { start += lens[seg]; seg++ }
                    val local = (tAll - start).coerceIn(0.0, lens[seg].toDouble())
                    val (si, so) = flags[seg]
                    val speed = abs(tilt(p, si, so, (local + 0.01).coerceAtMost(lens[seg].toDouble())) - tilt(p, si, so, local)) / 0.01
                    val n = if (speed > 2.0) p.blurFrames.coerceIn(3, 11) else 1
                    if (n == 1) {
                        drawScene(fCanvas, seg, local)
                    } else {
                        for (k in 0 until n) {
                            val tk = (local + (k / (n - 1.0) - 0.5) * (0.9 / FPS)).coerceIn(0.0, lens[seg].toDouble())
                            if (k == 0) {
                                drawScene(fCanvas, seg, tk)
                            } else {
                                drawScene(tCanvas, seg, tk)
                                accPaint.alpha = (255f / (k + 1)).toInt()
                                fCanvas.drawBitmap(tmp, 0f, 0f, accPaint)
                                accPaint.alpha = 255
                            }
                        }
                    }
                    FileOutputStream(File(framesDir, String.format(Locale.US, "f_%04d.jpg", f + 1))).use {
                        frame.compress(Bitmap.CompressFormat.JPEG, 92, it)
                    }
                    if (f % 3 == 0) onFrame(Bitmap.createScaledBitmap(frame, w / 3, h / 3, true))
                    onProgress(0.06f + 0.84f * (f + 1) / total)
                }
                frame.recycle(); tmp.recycle(); subject.recycle()

                onStatus("Rendering video...")
                val out = File(work, "out.mp4")
                FrameEncoder.encode(framesDir, "f_%04d.jpg", FPS, totalSec, out) { onProgress(0.9f + 0.09f * it) }
                onProgress(1f)
                exporter.publish(out)
            } finally {
                work.deleteRecursively()
            }
        }
    }

    // ---- Angle curves --------------------------------------------------------------------------

    /**
     * Subject tilt (radians) at segment time t:
     *  spin-in  -TH*(1-t/S)^2 (fast, decelerating), hold: gentle sway (zero at both ends),
     *  spin-out  TH*((t-tin-H)/S)^2 (accelerating). TH is whole turns, so the frame is upright at both
     *  ends and the angular speed matches across a cut.
     */
    private fun tilt(p: SteeringParams, spinIn: Boolean, spinOut: Boolean, t: Double): Double {
        val dir = if (p.clockwise) 1.0 else -1.0
        val th = dir * p.turns * 2.0 * PI
        val s = p.spinSec.toDouble()
        val tin = if (spinIn) s else 0.0
        val hold = p.holdSec.toDouble()
        return when {
            spinIn && t < tin -> -th * (1.0 - t / s).pow(2)
            t < tin + hold -> dir * 0.09 * sin(2.0 * PI * ((t - tin) / hold))
            else -> th * ((t - tin - hold) / s).pow(2)
        }
    }

    private fun isHold(p: SteeringParams, spinIn: Boolean, spinOut: Boolean, t: Double): Boolean {
        val tin = if (spinIn) p.spinSec.toDouble() else 0.0
        return t >= tin && t < tin + p.holdSec
    }

    // ---- Car interior (#050505) ----------------------------------------------------------------

    private fun buildInterior(w: Int, h: Int, wheelCx: Float, wheelCy: Float): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF050505.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // A-pillars.
        p.color = 0xFF080809.toInt()
        c.drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * 0.08f, 0f); lineTo(0f, h * 0.5f); close() }, p)
        c.drawPath(Path().apply { moveTo(w.toFloat(), 0f); lineTo(w * 0.92f, 0f); lineTo(w.toFloat(), h * 0.5f); close() }, p)

        // Dashboard silhouette with a thin rim light.
        val dash = Path().apply {
            moveTo(0f, h.toFloat()); lineTo(0f, h * 0.74f)
            quadTo(w / 2f, h * 0.66f, w.toFloat(), h * 0.74f)
            lineTo(w.toFloat(), h.toFloat()); close()
        }
        p.shader = LinearGradient(0f, h * 0.68f, 0f, h.toFloat(), 0xFF101013.toInt(), 0xFF050505.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(dash, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = 0xFF1B1B21.toInt()
        c.drawPath(Path().apply { moveTo(0f, h * 0.74f); quadTo(w / 2f, h * 0.66f, w.toFloat(), h * 0.74f) }, p)

        // Instrument-cluster glow behind the wheel.
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(wheelCx, wheelCy - h * 0.06f, w * 0.55f, 0x2825F4EE, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = RadialGradient(
            w / 2f, h / 2f, hypotF(w, h) * 0.6f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xCC000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        return bmp
    }

    private fun hypotF(a: Int, b: Int): Float = kotlin.math.hypot(a.toDouble(), b.toDouble()).toFloat()

    private class WheelPainter {
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF17171B.toInt() }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF2E2E36.toInt() }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF0A0A0C.toInt() }
        private val spoke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0xFF131317.toInt()
        }
        private val hub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0F0F12.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f; color = 0xAA25F4EE.toInt()
        }
        private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF25F4EE.toInt() }

        fun draw(c: Canvas, cx: Float, cy: Float, r: Float, angleRad: Double) {
            c.save()
            c.rotate(Math.toDegrees(angleRad).toFloat(), cx, cy)
            rim.strokeWidth = r * 0.17f
            c.drawCircle(cx, cy, r, rim)
            edge.strokeWidth = r * 0.025f
            c.drawCircle(cx, cy, r + r * 0.08f, edge)
            inner.strokeWidth = r * 0.03f
            c.drawCircle(cx, cy, r - r * 0.08f, inner)
            spoke.strokeWidth = r * 0.14f
            c.drawLine(cx, cy, cx - r * 0.92f, cy + r * 0.06f, spoke)
            c.drawLine(cx, cy, cx + r * 0.92f, cy + r * 0.06f, spoke)
            c.drawLine(cx, cy, cx, cy + r * 0.92f, spoke)
            c.drawCircle(cx, cy, r * 0.22f, hub)
            c.drawCircle(cx, cy, r * 0.22f, ring)
            c.drawRect(cx - r * 0.035f, cy - r - r * 0.085f, cx + r * 0.035f, cy - r + r * 0.085f, marker)
            c.restore()
        }
    }

    private companion object {
        const val FPS = 30
    }
}
