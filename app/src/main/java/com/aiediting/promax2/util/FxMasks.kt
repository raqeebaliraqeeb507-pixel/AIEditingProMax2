package com.aiediting.promax2.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import java.io.File
import java.io.FileOutputStream

/** Mask images used by export filters. */
object FxMasks {
    /**
     * Background-blur (bokeh) mask: black in the middle (subject stays sharp), white towards the
     * edges (blurred layer shows). Rendered at 1/4 size; FFmpeg scales it up with soft edges.
     */
    fun bokehMask(width: Int, height: Int, out: File): File {
        val w = (width / 4).coerceAtLeast(64)
        val h = (height / 4).coerceAtLeast(64)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            val r = maxOf(w, h) * 0.62f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w / 2f, h / 2f, r,
                    intArrayOf(Color.BLACK, Color.BLACK, Color.WHITE),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }
        return out
    }
}
