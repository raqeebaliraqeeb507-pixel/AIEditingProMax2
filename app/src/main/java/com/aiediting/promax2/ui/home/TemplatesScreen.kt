package com.aiediting.promax2.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.creator.TemplateTags
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.common.CreatorAvatar
import com.aiediting.promax2.ui.common.formatCount
import com.aiediting.promax2.ui.theme.EditorColors

private val PALETTE = listOf(
    Color(0xFF7C4DFF) to Color(0xFF311B92), Color(0xFF26C6DA) to Color(0xFF006064),
    Color(0xFFEF5350) to Color(0xFF7F0000), Color(0xFF66BB6A) to Color(0xFF1B5E20)
)

/** Card artwork colours: follow the template's filter, otherwise a stable pick from its id. */
internal fun accentFor(t: Template): Pair<Color, Color> = when (t.filter) {
    FilterPreset.VIVID -> Color(0xFFE040FB) to Color(0xFF4A148C)
    FilterPreset.WARM -> Color(0xFFFFB300) to Color(0xFFBF360C)
    FilterPreset.COOL -> Color(0xFF29B6F6) to Color(0xFF0D47A1)
    FilterPreset.MONO -> Color(0xFF757575) to Color(0xFF0A0A0A)
    FilterPreset.VINTAGE -> Color(0xFFA1887F) to Color(0xFF3E2723)
    FilterPreset.NONE -> PALETTE[Math.floorMod(t.id.hashCode(), PALETTE.size)]
}

private fun Template.meta(): String = "${slots.size} clips · ${formatTime(durationMs)}"

/** Template Flex: browse creator templates and start a project from one with a single tap. */
@Composable
fun TemplatesScreen(onUse: (Template) -> Unit) {
    val vm: TemplatesViewModel = viewModel()
    var detail by remember { mutableStateOf<Template?>(null) }
    val chips = listOf<String?>(null) + TemplateTags.ALL + TemplateTags.MINE

    Column(Modifier.fillMaxSize()) {
        Text(
            "Template Flex", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp)
        )
        Text(
            "Pick a template, choose your clips, and it builds the edit for you.",
            color = EditorColors.TextSecondary, fontSize = 12.sp,
            modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(chips) { c ->
                FilterChip(
                    selected = vm.tag == c,
                    onClick = { vm.tag = c },
                    label = { Text(c ?: "All") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
                        selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
                    )
                )
            }
        }

        val list = vm.visible
        if (list.isEmpty()) {
            Text(
                if (vm.tag == TemplateTags.MINE)
                    "You haven't published a template yet. Open a project and tap Post in the editor."
                else "No templates in this category yet.",
                color = EditorColors.TextSecondary, fontSize = 13.sp,
                modifier = Modifier.padding(24.dp)
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(list, key = { it.id }) { t ->
                TemplateCard(t, onOpen = { detail = t }, onUse = { onUse(t) })
            }
        }
    }

    detail?.let { t ->
        TemplateDetailDialog(t, onDismiss = { detail = null }, onUse = { detail = null; onUse(t) })
    }
}

@Composable
private fun TemplateCard(t: Template, onOpen: () -> Unit, onUse: () -> Unit) {
    val (from, to) = accentFor(t)
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(0.56f)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(from, to)))
            .clickable { onOpen() }
    ) {
        if (t.coverUri != null) {
            AsyncImage(
                model = t.coverUri, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.55f)
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)), startY = 250f)
            )
        )
        Text(
            t.tags.firstOrNull() ?: "Template",
            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.TopStart).padding(10.dp)
                .background(Color(0x66000000), RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        )
        Text(
            t.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp)
        )
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(t.meta(), color = Color(0xDDFFFFFF), fontSize = 11.sp)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CreatorAvatar(t.creatorName, t.creatorAvatarUri, 22.dp)
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        t.creatorName, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text("${formatCount(t.uses)} uses", color = Color(0xCCFFFFFF), fontSize = 10.sp)
                }
            }
            Button(
                onClick = onUse,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(38.dp),
                contentPadding = PaddingValues(0.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
            ) { Text("Use Template", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun TemplateDetailDialog(t: Template, onDismiss: () -> Unit, onUse: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = EditorColors.SurfaceHigh,
        title = { Text(t.title, color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CreatorAvatar(t.creatorName, t.creatorAvatarUri, 36.dp)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(t.creatorName, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(
                            "@${t.creatorUsername} · ${formatCount(t.creatorFollowers)} followers",
                            color = EditorColors.TextSecondary, fontSize = 12.sp
                        )
                    }
                }
                Text(
                    "${t.meta()} · ${t.aspect.label} · ${formatCount(t.uses)} uses",
                    color = Color.White, fontSize = 13.sp
                )
                Text(
                    "You'll pick ${t.replaceableCount} photo${if (t.replaceableCount == 1) "" else "s"} or video" +
                        "${if (t.replaceableCount == 1) "" else "s"}. They fill the slots in order.",
                    color = EditorColors.TextSecondary, fontSize = 12.sp
                )
                val look = buildList {
                    if (t.filter != FilterPreset.NONE) add("${t.filter.label} filter")
                    if (t.effect.name != "NONE") add("${t.effect.label} effect")
                    if (t.aiEnhance) add("AI enhance")
                    if (t.beatMarkersMs.isNotEmpty()) add("${t.beatMarkersMs.size} beat markers")
                    if (t.overlays.isNotEmpty()) add("${t.overlays.size} text/sticker layers")
                    if (t.slots.any { it.speed != 1f }) add("speed ramps")
                }
                if (look.isNotEmpty()) Text("Includes: ${look.joinToString(", ")}", color = EditorColors.TextSecondary, fontSize = 12.sp)
                Text("Tags: ${t.tags.joinToString(", ")}", color = EditorColors.TextSecondary, fontSize = 12.sp)
                if (t.isSample) {
                    Text(
                        "Sample template pre-loaded for offline testing.",
                        color = EditorColors.TextSecondary, fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onUse,
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
            ) { Text("Use Template", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close", color = Color.White) } }
    )
}
