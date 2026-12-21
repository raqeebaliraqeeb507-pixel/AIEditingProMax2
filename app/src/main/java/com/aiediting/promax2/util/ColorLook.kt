package com.aiediting.promax2.util

import android.graphics.ColorMatrix
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.FilterPreset
import java.util.Locale

/**
 * One definition of the "look" (filter + adjustments + effect) expressed twice:
 * as an Android [ColorMatrix] for the live preview, and as FFmpeg filter strings for export.
 * The two are close approximations of each other, not pixel-identical.
 */
object ColorLook {

    private fun f(v: Float): String = String.format(Locale.US, "%.3f", v)

    /** Live-preview matrix. Returns null when nothing needs to be applied. */
    fun previewMatrix(
        filter: FilterPreset, adj: Adjustments, enhance: Boolean = false, denoise: Boolean = false
    ): ColorMatrix? {
        if (filter == FilterPreset.NONE && adj.isNeutral && !enhance && !denoise) return null
        val m = ColorMatrix()

        when (filter) {
            FilterPreset.NONE -> Unit
            FilterPreset.VIVID -> {
                m.postConcat(ColorMatrix().apply { setSaturation(1.35f) })
                m.postConcat(contrastBrightness(1.1f, 0f))
            }
            FilterPreset.WARM -> m.postConcat(ColorMatrix().apply { setScale(1.08f, 1f, 0.9f, 1f) })
            FilterPreset.COOL -> m.postConcat(ColorMatrix().apply { setScale(0.92f, 1f, 1.1f, 1f) })
            FilterPreset.MONO -> m.postConcat(ColorMatrix().apply { setSaturation(0f) })
            FilterPreset.VINTAGE -> m.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        0.393f, 0.769f, 0.189f, 0f, 0f,
                        0.349f, 0.686f, 0.168f, 0f, 0f,
                        0.272f, 0.534f, 0.131f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        if (!adj.isNeutral) {
            m.postConcat(ColorMatrix().apply { setSaturation(adj.saturation) })
            m.postConcat(contrastBrightness(adj.contrast, adj.brightness))
        }
        if (enhance) {
            // AI Enhance: richer colour, punchier contrast, lifted shadows (+ sharpen shader in the preview).
            m.postConcat(ColorMatrix().apply { setSaturation(1.15f) })
            m.postConcat(contrastBrightness(1.18f, 0.04f))
        }
        if (denoise && !enhance) m.postConcat(contrastBrightness(1.03f, 0.01f))
        return m
    }

    private fun contrastBrightness(contrast: Float, brightness: Float): ColorMatrix {
        val t = 128f * (1f - contrast) + brightness * 255f
        return ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, t,
                0f, contrast, 0f, 0f, t,
                0f, 0f, contrast, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    /** FFmpeg video filters (in order) for the look, effect and AI options. */
    fun ffmpegFilters(
        filter: FilterPreset,
        adj: Adjustments,
        effect: EffectPreset,
        denoise: Boolean,
        enhance: Boolean
    ): List<String> {
        val out = mutableListOf<String>()

        if (denoise || enhance) out += "hqdn3d=3:3:6:6"

        when (filter) {
            FilterPreset.NONE -> Unit
            FilterPreset.VIVID -> out += "eq=saturation=1.35:contrast=1.1"
            FilterPreset.WARM -> out += "colorchannelmixer=rr=1.08:gg=1:bb=0.9"
            FilterPreset.COOL -> out += "colorchannelmixer=rr=0.92:gg=1:bb=1.1"
            FilterPreset.MONO -> out += "hue=s=0"
            FilterPreset.VINTAGE -> out +=
                "colorchannelmixer=rr=.393:rg=.769:rb=.189:gr=.349:gg=.686:gb=.168:br=.272:bg=.534:bb=.131"
        }

        if (!adj.isNeutral) {
            out += "eq=brightness=${f(adj.brightness)}:contrast=${f(adj.contrast)}:saturation=${f(adj.saturation)}"
        }

        when (effect) {
            EffectPreset.NONE -> Unit
            EffectPreset.BLUR -> out += "gblur=sigma=6"
            EffectPreset.SHARPEN -> out += "unsharp=5:5:1.0:5:5:0.0"
            EffectPreset.VIGNETTE -> out += "vignette=PI/4"
            EffectPreset.GRAIN -> out += "noise=alls=14:allf=t"
        }

        if (enhance) {
            out += "eq=contrast=1.18:brightness=0.04:saturation=1.15"
            out += "unsharp=5:5:1.2:5:5:0.0"
        }
        return out
    }
}
