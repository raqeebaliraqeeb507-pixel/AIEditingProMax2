package com.aiediting.promax2.ui.home

import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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

internal fun Template.meta(): String = "${slots.size} clips · ${formatTime(durationMs)}"

private fun Template.badges(): List<String> = buildList {
    if (speedCurve) add("Slow-mo curve")
    when (motion) { 1 -> add("Zoom punch"); 2 -> add("Shake cuts") }
    if (filter != FilterPreset.NONE) add(filter.label)
    add("$bpm BPM")
}

/**
 * Template Flex: vertical, auto-playing template cards (real stock videos, muted and looping).
 * "Use template" -> pick media -> Next -> real render -> preview -> export.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TemplatesScreen(onAutoEdit: (Uri, Boolean, Boolean) -> Unit, onOpen: (Template) -> Unit) {
    val vm: TemplatesViewModel = viewModel()
    val chips = listOf<String?>(null) + TemplateTags.ALL + TemplateTags.MINE
    val list = vm.visible

    val context = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
            volume = 0f
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Templates", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp)
        )
        AutoEditButton(onAutoEdit)
        TopCreatorsBanner(vm)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 6.dp)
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
        if (list.isEmpty()) {
            Text(
                if (vm.tag == TemplateTags.MINE)
                    "You haven't published a template yet. Open a project and tap Post in the editor."
                else "No templates in this category yet.",
                color = EditorColors.TextSecondary, fontSize = 13.sp,
                modifier = Modifier.padding(24.dp)
            )
            return@Column
        }

        val pager = rememberPagerState { list.size }
        val current = list.getOrNull(pager.currentPage)

        // Autoplay: whichever card is on screen plays its preview.
        LaunchedEffect(current?.id, current?.previewUrl) {
            val url = current?.previewUrl
            if (url == null) {
                player.stop()
                player.clearMediaItems()
            } else {
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                player.playWhenReady = true
            }
        }

        VerticalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            pageSpacing = 10.dp,
            key = { list[it].id },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) { page ->
            val t = list[page]
            TemplateCard(
                t = t, player = player, active = page == pager.currentPage,
                isFollowing = t.creatorId in vm.following,
                onFollow = { vm.toggleFollow(t.creatorId) },
                onUse = { onOpen(t) }
            )
        }
    }
}

@Composable
private fun AutoEditButton(onAutoEdit: (Uri, Boolean, Boolean) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var slowChip by rememberSaveable { mutableStateOf(false) }
    var cleanChip by rememberSaveable { mutableStateOf(false) }
    val words = text.lowercase()
    val slow = slowChip || listOf("slow mo", "slow-mo", "slowmo", "سلو مو", "سلومو").any { it in words }
    val clean = cleanChip || listOf("iphone", "آئی فون", "صاف کلر").any { it in words }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAutoEdit(uri, slow, clean)
    }

    Button(onClick = { open = true }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("Auto Edit")
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Auto Edit") },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("slow mo / صاف کلر") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = slow, onClick = { slowChip = !slowChip }, label = { Text("سلو مو") })
                    FilterChip(selected = clean, onClick = { cleanChip = !cleanChip }, label = { Text("iPhone") })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = slow || clean, onClick = { open = false; picker.launch(arrayOf("video/*")) }) {
                Text("ویڈیو چنیں")
            }
        }
    )
}

@Composable
private fun TopCreatorsBanner(vm: TemplatesViewModel) {
    val top = vm.topCreators
    if (top.isEmpty()) return
    Column(Modifier.padding(top = 6.dp)) {
        Text(
            "🏆 Top Creators", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, bottom = 4.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(top.size) { i ->
                val c = top[i]
                val on = c.id in vm.following
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(EditorColors.SurfaceHigh).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("#${i + 1}", color = EditorColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    CreatorAvatar(c.name, c.avatarUri, 30.dp)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(c.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "@${c.username} · ${formatCount(c.followers)}", color = EditorColors.TextSecondary,
                            fontSize = 10.sp, maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (on) {
                        OutlinedButton(
                            onClick = { vm.toggleFollow(c.id) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp)
                        ) { Text("Following", color = Color.White, fontSize = 11.sp) }
                    } else {
                        Button(
                            onClick = { vm.toggleFollow(c.id) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                        ) { Text("Follow", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateCard(
    t: Template, player: ExoPlayer, active: Boolean,
    isFollowing: Boolean, onFollow: () -> Unit, onUse: () -> Unit
) {
    val (from, to) = accentFor(t)
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(from, to)))
    ) {
        if (active && t.previewUrl != null) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                onRelease = { tv -> player.clearVideoTextureView(tv) },
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color(0x66000000), 0.35f to Color.Transparent,
                    0.6f to Color.Transparent, 1f to Color(0xE6000000)
                )
            )
        )
        Row(Modifier.align(Alignment.TopStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            t.tags.take(2).forEach {
                Text(
                    it, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Text(
                t.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                t.badges().forEach {
                    Text(
                        it, color = Color.White, fontSize = 10.sp,
                        modifier = Modifier.background(Color(0x55FFFFFF), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CreatorAvatar(t.creatorName, t.creatorAvatarUri, 30.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.creatorName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        "@${t.creatorUsername} · ${formatCount(t.uses)} uses · ${t.meta()}",
                        color = Color(0xCCFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (isFollowing) {
                    OutlinedButton(
                        onClick = onFollow, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp)
                    ) { Text("Following", color = Color.White, fontSize = 11.sp) }
                } else {
                    Button(
                        onClick = onFollow, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) { Text("Follow", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Button(
                onClick = onUse,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
            ) { Text("Use template", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}
