package com.aiediting.promax2.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.ui.theme.EditorColors

private class TemplateCard(val preset: ProjectPreset, val from: Color, val to: Color)

private val TEMPLATES = listOf(
    TemplateCard(
        ProjectPreset(
            "Vlog Vertical", "9:16 · 1080p · Vivid colors",
            AspectRatio.PORTRAIT, ExportResolution.P1080, FilterPreset.VIVID
        ),
        Color(0xFFE040FB), Color(0xFF7C4DFF)
    ),
    TemplateCard(
        ProjectPreset(
            "Cinematic Wide", "16:9 · 1080p · Vintage + vignette",
            AspectRatio.LANDSCAPE, ExportResolution.P1080, FilterPreset.VINTAGE, EffectPreset.VIGNETTE,
            Adjustments(contrast = 1.1f)
        ),
        Color(0xFF8D6E63), Color(0xFF3E2723)
    ),
    TemplateCard(
        ProjectPreset(
            "Noir", "9:16 · Black & white + film grain",
            AspectRatio.PORTRAIT, ExportResolution.P1080, FilterPreset.MONO, EffectPreset.GRAIN,
            Adjustments(contrast = 1.2f)
        ),
        Color(0xFF616161), Color(0xFF111111)
    ),
    TemplateCard(
        ProjectPreset(
            "Golden Hour", "9:16 · Warm tone + sharpen",
            AspectRatio.PORTRAIT, ExportResolution.P1080, FilterPreset.WARM, EffectPreset.SHARPEN,
            Adjustments(brightness = 0.05f, saturation = 1.15f)
        ),
        Color(0xFFFFB300), Color(0xFFE65100)
    ),
    TemplateCard(
        ProjectPreset(
            "Cool Reel", "9:16 · Cool tone + sharpen",
            AspectRatio.PORTRAIT, ExportResolution.P1080, FilterPreset.COOL, EffectPreset.SHARPEN
        ),
        Color(0xFF29B6F6), Color(0xFF01579B)
    ),
    TemplateCard(
        ProjectPreset(
            "Ultra HD Clean", "16:9 · 4K 60fps · Enhance + denoise",
            AspectRatio.LANDSCAPE, ExportResolution.K4, enhance = true, denoise = true
        ),
        Color(0xFF25F4EE), Color(0xFF00695C)
    )
)

/** Each template is a real starting configuration: pick media and the project opens with it applied. */
@Composable
fun TemplatesScreen(onUse: (ProjectPreset) -> Unit) {
    Column {
        Text(
            "Templates", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp)
        )
        Text(
            "Pick a look, choose your clips, and start editing with it applied.",
            color = EditorColors.TextSecondary, fontSize = 12.sp,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 8.dp)
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(TEMPLATES) { t ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.8f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(t.from, t.to)))
                        .clickable { onUse(t.preset) }
                        .padding(14.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    Column {
                        Text(t.preset.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(t.preset.description, color = Color(0xCCFFFFFF), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}
