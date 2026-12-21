package com.aiediting.promax2.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import java.io.File
import java.io.FileOutputStream

/**
 * Text and sticker overlays are rasterized with Android's own text engine into a transparent,
 * full-frame PNG, which FFmpeg then composites. This avoids depending on FFmpeg's drawtext
 * (freetype/fontconfig), and supports emoji and any script the device can render.
 */
object OverlayRenderer {

    /** Text glyph height as a fraction of the frame height. The preview uses the same value. */
    const val TEXT_HEIGHT_FRACTION = 0.07f

    /** Emoji sticker height as a fraction of the frame height. The preview uses the same value. */
    const val STICKER_HEIGHT_FRACTION = 0.16f

    fun renderToPng(overlay: OverlayClip, width: Int, height: Int, outFile: File): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                color = Color.WHITE
            }

            val cx = overlay.posX * width
            val cy = overlay.posY * height

            when (overlay.kind) {
                OverlayKind.TEXT -> {
                    paint.textSize = height * TEXT_HEIGHT_FRACTION
                    paint.typeface = typefaceFor(overlay.font)
                    when (overlay.style) {
                        1 -> { // pop: yellow fill with a thick black outline
                            val stroke = Paint(paint).apply {
                                style = Paint.Style.STROKE; strokeWidth = height * 0.012f; color = Color.BLACK
                                strokeJoin = Paint.Join.ROUND; clearShadowLayer()
                            }
                            drawLines(canvas, overlay.label, stroke, cx, cy)
                            paint.color = Color.parseColor("#FFE600")
                            drawLines(canvas, overlay.label, paint, cx, cy)
                        }
                        2 -> { // glow: white text with a neon cyan halo (drawn twice for strength)
                            paint.setShadowLayer(height * 0.022f, 0f, 0f, Color.parseColor("#00E5FF"))
                            drawLines(canvas, overlay.label, paint, cx, cy)
                            drawLines(canvas, overlay.label, paint, cx, cy)
                        }
                        else -> {
                            paint.setShadowLayer(height * 0.006f, 0f, 0f, Color.BLACK)
                            drawLines(canvas, overlay.label, paint, cx, cy)
                        }
                    }
                }
                OverlayKind.STICKER -> {
                    paint.textSize = height * STICKER_HEIGHT_FRACTION
                    drawLines(canvas, overlay.label, paint, cx, cy)
                }
                OverlayKind.MEDIA -> Unit // media overlays are composited directly from their source
            }

            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        return outFile
    }

    /** Nastaliq uses the device's Nastaliq font if it ships one; otherwise Android falls back to its Arabic-script font. */
    fun typefaceFor(font: Int): Typeface =
        if (font == 1) Typeface.create("noto-nastaliq-urdu", Typeface.BOLD) else Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private fun drawLines(canvas: Canvas, text: String, paint: Paint, cx: Float, cy: Float) {
        val lines = text.split("\n")
        val lineHeight = paint.fontSpacing
        val blockHeight = lineHeight * lines.size
        var y = cy - blockHeight / 2f - paint.ascent()
        for (line in lines) {
            canvas.drawText(line, cx, y, paint)
            y += lineHeight
        }
    }
}
