package com.aiediting.promax2.util

import android.annotation.SuppressLint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.aiediting.promax2.data.EffectPreset

/**
 * Live-preview pixel effects (blur / sharpen / denoise / AI-enhance clarity) as a GPU RenderEffect.
 * Sharpen uses an AGSL kernel (Android 13+); blur needs Android 12+. Older devices still get the
 * ColorLook contrast/brightness/saturation part of the look.
 */
object PreviewFx {

    private const val SHARPEN_AGSL = """
        uniform shader content;
        uniform float amount;
        half4 main(float2 c) {
            half4 col = content.eval(c);
            half4 n = content.eval(c + float2(0.0, -1.5)) + content.eval(c + float2(0.0, 1.5))
                    + content.eval(c + float2(-1.5, 0.0)) + content.eval(c + float2(1.5, 0.0));
            half4 s = col + half(amount) * (4.0 * col - n);
            return half4(clamp(s.rgb, 0.0, 1.0), col.a);
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun sharpen(amount: Float): RenderEffect {
        val shader = RuntimeShader(SHARPEN_AGSL)
        shader.setFloatUniform("amount", amount)
        return RenderEffect.createRuntimeShaderEffect(shader, "content")
    }

    @SuppressLint("NewApi")
    fun build(effect: EffectPreset, enhance: Boolean, denoise: Boolean): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val list = mutableListOf<RenderEffect>()
            if (denoise && !enhance) list += RenderEffect.createBlurEffect(1.6f, 1.6f, Shader.TileMode.CLAMP)
            if (effect == EffectPreset.BLUR) list += RenderEffect.createBlurEffect(14f, 14f, Shader.TileMode.CLAMP)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (enhance) list += sharpen(1.25f)
                else if (effect == EffectPreset.SHARPEN) list += sharpen(0.9f)
            }
            if (list.isEmpty()) return@runCatching null
            var fx = list.first()
            for (i in 1 until list.size) fx = RenderEffect.createChainEffect(list[i], fx)
            fx.asComposeRenderEffect()
        }.getOrNull()
    }
}
