package com.aiediting.promax2.util

import android.graphics.BitmapFactory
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

    fun renderToPng(overlay: OverlayClip, width: Int, height: Int, outFile: File, reveal: Float = 1f): File {
        val bitmap = renderBitmap(overlay, width, height, reveal)
        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return outFile
    }

    /** Characters shown at [reveal], counted in grapheme clusters. */
    fun visibleChars(text: String, reveal: Float): Int {
        if (reveal >= 1f) return text.length
        val breaks = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
        val ends = generateSequence { breaks.next().takeIf { n -> n != java.text.BreakIterator.DONE } }.toList()
        val n = kotlin.math.ceil(ends.size * reveal.coerceAtLeast(0f)).toInt()
        return if (n == 0) 0 else ends[n - 1]
    }

    fun renderBitmap(overlay: OverlayClip, width: Int, height: Int, reveal: Float = 1f): Bitmap {
        val visible = visibleChars(overlay.label, reveal)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        run {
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
                    paint.typeface = typefaceFor(overlay.font, overlay.fontName)
                    if (overlay.bgOpacity > 0f) {
                        val lines = overlay.label.split("\n")
                        val lh = paint.fontSpacing
                        val bw = lines.maxOf { paint.measureText(it) } + lh * 0.6f
                        val bh = lh * lines.size + lh * 0.3f
                        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = overlay.bgColor
                            alpha = (overlay.bgOpacity * 255).toInt().coerceIn(0, 255)
                        }
                        val r = overlay.bgRadius * lh / 2f
                        canvas.drawRoundRect(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2, r, r, box)
                    }
                    when (overlay.style) {
                        1 -> { // pop: yellow fill with a thick black outline
                            val stroke = Paint(paint).apply {
                                style = Paint.Style.STROKE; strokeWidth = height * 0.012f; color = Color.BLACK
                                strokeJoin = Paint.Join.ROUND; clearShadowLayer()
                            }
                            drawLines(canvas, overlay.label, stroke, cx, cy, visible)
                            paint.color = Color.parseColor("#FFE600")
                            drawLines(canvas, overlay.label, paint, cx, cy, visible)
                        }
                        2 -> { // glow: white text with a neon cyan halo (drawn twice for strength)
                            paint.setShadowLayer(height * 0.022f, 0f, 0f, Color.parseColor("#00E5FF"))
                            drawLines(canvas, overlay.label, paint, cx, cy, visible)
                            drawLines(canvas, overlay.label, paint, cx, cy, visible)
                        }
                        else -> {
                            paint.setShadowLayer(height * 0.006f, 0f, 0f, Color.BLACK)
                            drawLines(canvas, overlay.label, paint, cx, cy, visible)
                        }
                    }
                }
                OverlayKind.STICKER -> {
                    paint.textSize = height * STICKER_HEIGHT_FRACTION
                    drawLines(canvas, overlay.label, paint, cx, cy)
                }
                OverlayKind.MEDIA -> Unit // media overlays are composited directly from their source
            }
        }
        return bitmap
    }

    /** A text/sticker drawn [zoom] times larger and cropped around its center, so it can be rotated and scaled. */
    fun renderSprite(overlay: OverlayClip, width: Int, height: Int, zoom: Float, outFile: File): File {
        val w = (width * zoom).toInt()
        val h = (height * zoom).toInt()
        renderToPng(overlay.copy(posX = 0.5f, posY = 0.5f), w, h, outFile)
        val full = BitmapFactory.decodeFile(outFile.absolutePath)
        val row = IntArray(w)
        var dx = 1
        var dy = 1
        for (y in 0 until h) {
            full.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if (row[x] ushr 24 != 0) {
                dx = maxOf(dx, kotlin.math.abs(x - w / 2) + 1)
                dy = maxOf(dy, kotlin.math.abs(y - h / 2) + 1)
            }
        }
        dx = minOf(dx, w / 2)
        dy = minOf(dy, h / 2)
        val cut = Bitmap.createBitmap(full, w / 2 - dx, h / 2 - dy, dx * 2, dy * 2)
        FileOutputStream(outFile).use { cut.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return outFile
    }

    /** Typewriter export: one numbered PNG per output frame, all cropped like the full text. Returns the pattern. */
    fun renderFrames(overlay: OverlayClip, width: Int, height: Int, zoom: Float, fps: Int, dir: File): File {
        dir.mkdirs()
        val w = (width * zoom).toInt()
        val h = (height * zoom).toInt()
        val full = renderSprite(overlay, width, height, zoom, File(dir, "full.png"))
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(full.absolutePath, size)
        val states = HashMap<Int, File>()
        val centred = overlay.copy(posX = 0.5f, posY = 0.5f)
        val frames = (overlay.durationMs * fps / 1000).toInt().coerceAtLeast(1)
        for (i in 0 until frames) {
            val reveal = overlay.animAt(i * 1000L / fps).reveal
            val state = states.getOrPut(visibleChars(overlay.label, reveal)) {
                val whole = renderBitmap(centred, w, h, reveal)
                val cut = Bitmap.createBitmap(whole, (w - size.outWidth) / 2, (h - size.outHeight) / 2, size.outWidth, size.outHeight)
                val png = File(dir, "s${states.size}.png")
                FileOutputStream(png).use { cut.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (cut !== whole) cut.recycle()
                whole.recycle()
                png
            }
            state.copyTo(File(dir, "f_%05d.png".format(java.util.Locale.US, i)), overwrite = true)
        }
        return File(dir, "f_%05d.png")
    }

    /** Nastaliq uses the device's Nastaliq font if it ships one; otherwise Android falls back to its Arabic-script font. */
    fun typefaceFor(font: Int, name: String = ""): Typeface =
        if (name.startsWith("/")) runCatching { Typeface.createFromFile(name) }.getOrDefault(Typeface.DEFAULT_BOLD)
        else if (name.isNotEmpty()) Typeface.create(name, Typeface.BOLD)
        else if (font == 1) Typeface.create("noto-nastaliq-urdu", Typeface.BOLD) else Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private fun drawLines(canvas: Canvas, text: String, paint: Paint, cx: Float, cy: Float, visible: Int = text.length) {
        val lines = text.split("\n")
        val lineHeight = paint.fontSpacing
        val blockHeight = lineHeight * lines.size
        var y = cy - blockHeight / 2f - paint.ascent()
        var left = visible
        for (line in lines) {
            if (left >= line.length) canvas.drawText(line, cx, y, paint)
            else if (left > 0) {
                // Anchor at the line's start edge so typed letters do not slide.
                val rtl = java.text.Bidi(line, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight().not()
                val half = paint.measureText(line) / 2
                val p = Paint(paint).apply { textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT }
                canvas.drawText(line.substring(0, left), if (rtl) cx + half else cx - half, y, p)
            }
            left -= line.length + 1
            y += lineHeight
        }
    }
}

