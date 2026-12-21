package com.aiediting.promax2.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * What the user's motion prompt asks for. Everything here is rendered on-device, for free:
 * camera curves (zoom / pan / roll / walk-bob / shake), particles (rain / snow / sparks),
 * and colour grading (neon / dark mood / warm / cool / cinematic / grain / glow).
 */
class MotionSpec(
    val zoomFrom: Float = 1f,
    val zoomTo: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val rollDeg: Float = 0f,
    val shake: Float = 0f,
    val bob: Float = 0f,
    val timeScale: Float = 1f,
    val rain: Boolean = false,
    val snow: Boolean = false,
    val sparks: Boolean = false,
    val glow: Float = 0f,
    val neon: Boolean = false,
    val dark: Boolean = false,
    val cinematic: Boolean = false,
    val warm: Boolean = false,
    val cool: Boolean = false,
    val grain: Boolean = false,
    val labels: List<String> = emptyList()
) {
    companion object {
        /** No motion at all (used when the steering subject should stay a plain photo). */
        val STATIC = MotionSpec()

        fun parse(prompt: String): MotionSpec {
            val t = prompt.lowercase()
            fun has(vararg k: String) = k.any { it in t }
            val labels = mutableListOf<String>()

            val steer = has("steer", "wheel", "turn", "drift", "spin", "swerve")
            val zoomOut = has("zoom out", "zoom-out", "pull back", "pull out", "reveal", "dolly out")
            val zoomIn = has("zoom in", "zoom-in", "push in", "push-in", "closer", "dolly in")
            val walk = has("walk", "tracking", "follow", "stroll", "run", "travel", "drone", "fly")
            val pan = has("pan", "sweep", "slide")
            val shake = has("shake", "earthquake", "handheld", "impact", "explosion", "bump", "rumble")
            val slow = has("slow")
            val fast = !slow && has("fast", "speed", "hyper", "quick", "rush")
            val rain = has("rain", "storm", "drizzle", "monsoon", "wet", "thunder")
            val snow = has("snow", "winter", "blizzard", "frost", "flake")
            val sparks = has("fire", "spark", "ember", "flame", "burn", "firework", "explosion")
            val neon = has("neon", "cyberpunk", "synthwave", "vaporwave", "night city", "glitch")
            val dark = has("sad", "dark", "moody", "horror", "lonely", "gloomy", "melanchol", "noir", "scary", "cry")
            val cinematic = has("cinematic", "movie", "film look", "epic")
            val glow = has("glow", "dream", "bloom", "magic", "soft", "golden", "cinematic", "neon")
            val grain = has("vintage", "retro", "old film", "grain", "8mm")
            val warm = sparks || has("sunset", "warm", "golden hour", "golden")
            val cool = rain || snow || has("cold", "ice", "blue")

            var zf = 1f
            var zt = 1.16f
            when {
                zoomOut -> { zf = 1.3f; zt = 1f; labels += "Zoom out" }
                zoomIn -> { zf = 1f; zt = 1.32f; labels += "Zoom in" }
            }
            var panX = 0f
            var panY = 0f
            var bob = 0f
            if (walk) { panX = 0.07f; bob = 1f; zt = minOf(zt, 1.1f).coerceAtLeast(zf); labels += "Camera walk" }
            else if (pan) { panX = 0.1f; labels += "Camera pan" }
            val roll = if (steer) 22f else 0f
            if (steer) labels += "Steering turn"
            if (shake) labels += "Shake"
            if (slow) labels += "Slow-mo"
            if (fast) labels += "Fast"
            if (rain) labels += "Rain"
            if (snow) labels += "Snow"
            if (sparks) labels += "Fire sparks"
            if (neon) labels += "Neon"
            if (cinematic) labels += "Cinematic"
            if (glow && !neon && !cinematic) labels += "Glow"
            if (dark) labels += "Sad / dark mood"
            if (grain) labels += "Film grain"
            if (labels.isEmpty()) labels += "Smooth push-in"

            return MotionSpec(
                zoomFrom = zf, zoomTo = zt, panX = panX, panY = panY, rollDeg = roll,
                shake = if (shake) 1f else 0f, bob = bob,
                timeScale = if (slow) 0.5f else if (fast) 1.7f else 1f,
                rain = rain, snow = snow, sparks = sparks,
                glow = if (glow) 0.45f else 0f,
                neon = neon, dark = dark, cinematic = cinematic, warm = warm, cool = cool && !neon,
                grain = grain, labels = labels
            )
        }
    }
}

/**
 * Draws one frame of the animated photo: camera motion + colour grade + glow + particles + overlays.
 * [draw] paints onto a canvas of exactly [w] x [h] pixels.
 */
class MotionRenderer(
    private val photo: Bitmap,
    private val spec: MotionSpec,
    private val w: Int,
    private val h: Int,
    seed: Long = 11L
) {
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val fx = Paint(Paint.ANTI_ALIAS_FLAG)
    private val addPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val baseGrade: ColorMatrix = buildGrade()
    private val glowBitmap: Bitmap? = if (spec.glow > 0f) {
        Bitmap.createScaledBitmap(photo, max(8, photo.width / 14), max(8, photo.height / 14), true)
    } else null
    private val vignette: Paint
    private val neonWash: Paint?
    private val unit = w / 720f

    private class P(val x: Float, val y: Float, val v: Float, val s: Float, val ph: Float, val a: Int)

    private val rnd = Random(seed)
    private val drops = if (spec.rain) List(150) {
        P(rnd.nextFloat() * w * 1.3f - w * 0.1f, rnd.nextFloat() * h, h * (1.5f + rnd.nextFloat() * 1.1f),
            h * (0.03f + rnd.nextFloat() * 0.04f), 0f, 80 + rnd.nextInt(100))
    } else emptyList()
    private val flakes = if (spec.snow) List(130) {
        P(rnd.nextFloat() * w, rnd.nextFloat() * h, h * (0.06f + rnd.nextFloat() * 0.1f),
            unit * (1.5f + rnd.nextFloat() * 4f), rnd.nextFloat() * 6.28f, 150 + rnd.nextInt(100))
    } else emptyList()
    private val embers = if (spec.sparks) List(100) {
        P(rnd.nextFloat() * w, rnd.nextFloat() * h * 1.1f, h * (0.12f + rnd.nextFloat() * 0.25f),
            unit * (2f + rnd.nextFloat() * 4f), rnd.nextFloat() * 6.28f, 160 + rnd.nextInt(95))
    } else emptyList()

    init {
        val strength = when {
            spec.dark -> 0.8f
            spec.cinematic || spec.rain || spec.neon -> 0.55f
            else -> 0.28f
        }
        val r = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.55f
        vignette = Paint().apply {
            shader = RadialGradient(
                w / 2f, h / 2f, r, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((strength * 255).toInt(), 0, 0, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        neonWash = if (spec.neon) Paint().apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0x66FF00CC, 0x6600E5FF, Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        } else null
    }

    private fun buildGrade(): ColorMatrix {
        var sat = 1f
        var con = 1f
        var bri = 0f
        var r = 1f
        var g = 1f
        var b = 1f
        if (spec.dark) { sat *= 0.55f; con *= 1.1f; bri -= 0.1f; r *= 0.9f; g *= 0.95f; b *= 1.1f }
        if (spec.neon) { sat *= 1.5f; con *= 1.15f; r *= 1.1f; g *= 0.9f; b *= 1.25f }
        if (spec.cool) { sat *= 0.92f; r *= 0.9f; b *= 1.12f; bri -= 0.03f }
        if (spec.warm) { sat *= 1.15f; r *= 1.12f; b *= 0.85f }
        if (spec.cinematic) { sat *= 1.08f; con *= 1.12f; r *= 1.04f; b *= 0.96f }
        if (spec.grain) { sat *= 0.8f; r *= 1.06f; b *= 0.88f }
        val m = ColorMatrix().apply { setSaturation(sat) }
        m.postConcat(ColorMatrix().apply { setScale(r, g, b, 1f) })
        val t = 128f * (1f - con) + bri * 255f
        m.postConcat(ColorMatrix(floatArrayOf(
            con, 0f, 0f, 0f, t, 0f, con, 0f, 0f, t, 0f, 0f, con, 0f, t, 0f, 0f, 0f, 1f, 0f
        )))
        return m
    }

    private fun ease(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** @param tNorm 0..1 position in the clip, @param sec real seconds into the clip. */
    fun draw(c: Canvas, tNorm: Float, sec: Float, fadeIn: Boolean = false) {
        val s = sec * spec.timeScale
        val e = ease(tNorm)
        val zoom = spec.zoomFrom + (spec.zoomTo - spec.zoomFrom) * e
        val rollDeg = if (spec.rollDeg != 0f) spec.rollDeg * sin(2.0 * PI * tNorm * 0.9).toFloat() else 0f
        val shakeAmp = spec.shake * w * 0.012f
        val sx = shakeAmp * (sin(s * 47f) + 0.6f * sin(s * 83f + 1f))
        val sy = shakeAmp * (sin(s * 53f + 2f) + 0.6f * sin(s * 91f))
        val bobY = spec.bob * h * 0.006f * sin(2f * PI.toFloat() * 1.9f * s)
        val bobX = spec.bob * w * 0.003f * sin(2f * PI.toFloat() * 0.95f * s)
        val tx = spec.panX * w * (e - 0.5f) + sx + bobX
        val ty = spec.panY * h * (e - 0.5f) + sy + bobY

        val pad = 1f + abs(Math.toRadians(rollDeg.toDouble())).toFloat() * 1.3f +
            abs(spec.panX) + abs(spec.panY) + spec.shake * 0.05f + spec.bob * 0.03f + 0.02f
        val cover = max(w / photo.width.toFloat(), h / photo.height.toFloat()) * pad * zoom

        if (spec.sparks) {
            val flick = 1f + 0.05f * sin(s * 23f) + 0.03f * sin(s * 37f)
            val cm = ColorMatrix(baseGrade).apply { postConcat(ColorMatrix().apply { setScale(flick, flick, flick, 1f) }) }
            photoPaint.colorFilter = ColorMatrixColorFilter(cm)
        } else {
            photoPaint.colorFilter = ColorMatrixColorFilter(baseGrade)
        }

        c.drawColor(Color.BLACK)
        c.save()
        c.translate(w / 2f + tx, h / 2f + ty)
        c.rotate(rollDeg)
        c.scale(cover, cover)
        c.translate(-photo.width / 2f, -photo.height / 2f)
        c.drawBitmap(photo, 0f, 0f, photoPaint)
        glowBitmap?.let { gb ->
            glowPaint.alpha = ((0.35f + 0.15f * sin(s * 2f)) * spec.glow / 0.45f * 255f).toInt().coerceIn(0, 255)
            c.save()
            c.scale(photo.width / gb.width.toFloat(), photo.height / gb.height.toFloat())
            c.drawBitmap(gb, 0f, 0f, glowPaint)
            c.restore()
        }
        c.restore()

        neonWash?.let {
            it.alpha = (150 + 60 * sin(s * 2.5f)).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), it)
        }
        if (spec.rain) {
            if (sin(s * 0.9f) > 0.985f) c.drawColor(0x33FFFFFF)
            fx.color = Color.rgb(200, 215, 240)
            fx.strokeWidth = unit * 1.6f
            for (d in drops) {
                val y = (d.y + d.v * s) % (h + d.s) - d.s
                val x = d.x - 0.18f * y
                fx.alpha = d.a
                c.drawLine(x, y, x - d.s * 0.18f, y + d.s, fx)
            }
        }
        if (spec.snow) {
            fx.color = Color.WHITE
            for (f in flakes) {
                val y = (f.y + f.v * s) % (h + f.s * 2) - f.s
                val x = f.x + sin(s * 1.3f + f.ph) * unit * 26f
                fx.alpha = f.a
                c.drawCircle(x, y, f.s, fx)
            }
        }
        if (spec.sparks) {
            for (p in embers) {
                val rise = (p.y + p.v * s) % (h * 1.1f)
                val y = h - rise
                val x = p.x + sin(s * 3f + p.ph) * unit * 22f
                val life = (y / h).coerceIn(0f, 1f)
                val tw = 0.6f + 0.4f * sin(s * 14f + p.ph)
                addPaint.color = Color.rgb(255, (120 + 110 * (1f - life)).toInt().coerceAtMost(255), 40)
                addPaint.alpha = (p.a * life * tw).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, p.s * 2.2f, addPaint)
                addPaint.color = Color.rgb(255, 240, 180)
                addPaint.alpha = (p.a * life * tw).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, p.s * 0.7f, addPaint)
            }
        }
        if (spec.grain) {
            val gr = Random((sec * 1000f).toInt())
            repeat(320) {
                fx.color = if (gr.nextBoolean()) Color.WHITE else Color.BLACK
                fx.alpha = 36
                c.drawCircle(gr.nextFloat() * w, gr.nextFloat() * h, unit * 1.2f, fx)
            }
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignette)
        if (spec.cinematic) {
            fx.color = Color.BLACK
            fx.alpha = 255
            c.drawRect(0f, 0f, w.toFloat(), h * 0.1f, fx)
            c.drawRect(0f, h * 0.9f, w.toFloat(), h.toFloat(), fx)
        }
        if (fadeIn && sec < 0.4f) {
            fx.color = Color.BLACK
            fx.alpha = ((1f - sec / 0.4f) * 255f).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fx)
        }
    }

}
