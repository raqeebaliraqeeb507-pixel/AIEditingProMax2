package com.aiediting.promax2.ui.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.TextAnim
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.ColorLook
import com.aiediting.promax2.util.OnlineLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun Chips(labels: List<String>, selected: String, onPick: (String) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(labels) { l ->
            FilterChip(selected = l == selected, onClick = { onPick(l) }, label = { Text(l, fontSize = 12.sp) },
                modifier = Modifier.padding(horizontal = 3.dp),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
                    selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black))
        }
    }
}

@Composable
private fun SearchBar(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, singleLine = true, placeholder = { Text("Search") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
}

@Composable
private fun LevelSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(84.dp))
        Slider(value.coerceIn(range.start, range.endInclusive), onChange, valueRange = range,
            modifier = Modifier.weight(1f).height(32.dp))
    }
}

@Composable
internal fun DuckingPanel(vm: EditorViewModel) {
    val p = vm.project
    Column {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Ducking", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(p.autoDuck, { vm.setDucking(it, p.duckLevel) })
        }
        if (p.autoDuck) LevelSlider("Music ${(p.duckLevel * 100).toInt()}%", p.duckLevel, 0.05f..1f) { vm.setDucking(true, it) }
    }
}

@Composable
internal fun TextAnimPanel(vm: EditorViewModel, o: OverlayClip) {
    var slot by remember { mutableIntStateOf(0) }
    val current = listOf(o.animIn, o.animOut, o.animLoop)[slot]
    Column {
        TabRow(selectedTabIndex = slot) {
            listOf("In", "Out", "Loop").forEachIndexed { i, t -> Tab(i == slot, { slot = i }, text = { Text(t) }) }
        }
        Chips(TextAnim.values().map { it.label }, current.label) { l ->
            vm.setTextAnim(o.id, slot, TextAnim.values().first { it.label == l })
        }
    }
}

@Composable
internal fun FontLibrary(vm: EditorViewModel, o: OverlayClip) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("System") }
    val found = if (query.isBlank()) OnlineLibrary.fonts.getValue(category)
    else OnlineLibrary.fonts.values.flatten().filter { it.contains(query, true) }.ifEmpty { listOf(query.trim()) }
    Column {
        SearchBar(query) { query = it }
        Chips(OnlineLibrary.fonts.keys.toList(), category) { category = it; query = "" }
        Chips(listOf("Default") + found, "") { vm.setFont(o.id, if (it == "Default") "" else it) }
    }
}

@Composable
internal fun MusicLibrary(vm: EditorViewModel) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Lofi") }
    val term = query.ifBlank { category }
    val tracks by produceState(emptyList<OnlineLibrary.Track>(), term) {
        delay(400)
        value = withContext(Dispatchers.IO) { OnlineLibrary.searchMusic(context, term) }
    }
    Column {
        SearchBar(query) { query = it }
        Chips(listOf("Lofi", "Cinematic", "Happy", "Ambient", "Beat"), category) { category = it; query = "" }
        LazyRow {
            items(tracks) { t ->
                TextButton(onClick = { vm.addLibraryMusic(t) }) {
                    Text("♪ " + t.title.take(28) + if (t.credit.isEmpty()) "" else "\n${t.credit.take(28)}", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun StickerLibrary(vm: EditorViewModel, emojis: @Composable () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Emoji") }
    val term = query.ifBlank { if (category == "Emoji") "" else category.lowercase() }
    val icons by produceState(emptyList<String>(), term) {
        value = emptyList()
        if (term.isNotEmpty()) { delay(400); value = withContext(Dispatchers.IO) { OnlineLibrary.searchIcons(term) } }
    }
    Column {
        SearchBar(query) { query = it }
        Chips(listOf("Emoji", "Heart", "Party", "Arrow", "Social", "Nature"), category) { category = it; query = "" }
        if (term.isEmpty()) emojis() else LazyRow {
            items(icons) { name ->
                // Thumbnails reuse the cached PNG that gets added to the timeline.
                val thumb by produceState<Bitmap?>(null, name) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { android.graphics.BitmapFactory.decodeFile(OnlineLibrary.icon(context, name).path) }.getOrNull()
                    }
                }
                IconButton(onClick = { vm.addIconSticker(name) }) {
                    thumb?.let { Image(it.asImageBitmap(), name, Modifier.size(36.dp)) } ?: Text("…", color = Color.White)
                }
            }
        }
    }
}

/** Adjust tabs: Basic (the existing panel), HSL, Curves, LUT. */
@Composable
internal fun AdjustTabs(vm: EditorViewModel, basic: @Composable () -> Unit) {
    var tab by remember { mutableStateOf("Basic") }
    Column {
        Chips(listOf("Basic", "HSL", "Curves", "LUT"), tab) { tab = it }
        if (tab == "Basic") basic() else {
            GradePreview(vm)
            Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
                when (tab) { "HSL" -> HslPanel(vm); "Curves" -> CurvesPanel(vm); else -> LutPanel(vm) }
            }
        }
    }
}

/** Exact HSL/curves/LUT on the frame under the playhead (the main canvas is only approximate). */
@Composable
private fun GradePreview(vm: EditorViewModel) {
    val frame by produceState<Bitmap?>(null, vm.playheadMs / 500, vm.selection) {
        value = vm.trackingFrame()?.let { Bitmap.createScaledBitmap(it, 160, (160 * it.height / it.width).coerceAtLeast(1), true) }
    }
    val adj = vm.project.adjustments
    val graded by produceState<Bitmap?>(null, frame, adj) {
        val src = frame ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val px = IntArray(src.width * src.height)
            src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
            for (i in px.indices) {
                val c = ColorLook.grade(adj, (px[i] shr 16 and 255) / 255f, (px[i] shr 8 and 255) / 255f, (px[i] and 255) / 255f)
                px[i] = android.graphics.Color.rgb((c[0] * 255).toInt().coerceIn(0, 255),
                    (c[1] * 255).toInt().coerceIn(0, 255), (c[2] * 255).toInt().coerceIn(0, 255))
            }
            Bitmap.createBitmap(px, src.width, src.height, Bitmap.Config.ARGB_8888)
        }
    }
    graded?.let { Image(it.asImageBitmap(), "Color preview", Modifier.fillMaxWidth().height(80.dp)) }
}

@Composable
private fun HslPanel(vm: EditorViewModel) {
    val names = listOf("Red", "Orange", "Yellow", "Green", "Cyan", "Blue", "Purple", "Magenta")
    var band by remember { mutableStateOf("Red") }
    val adj = vm.project.adjustments
    Chips(names, band) { band = it }
    listOf("Hue", "Saturation", "Luminance").forEachIndexed { k, label ->
        val i = names.indexOf(band) * 3 + k
        LevelSlider(label, adj.hsl[i], -1f..1f) { v ->
            vm.setAdjustments(adj.copy(hsl = adj.hsl.toMutableList().also { it[i] = v }))
        }
    }
}

@Composable
private fun CurvesPanel(vm: EditorViewModel) {
    val names = listOf("RGB", "R", "G", "B")
    var channel by remember { mutableStateOf("RGB") }
    val c = names.indexOf(channel)
    val latest by rememberUpdatedState(vm.project.adjustments)
    Chips(names, channel) { channel = it }
    val color = listOf(Color.White, Color.Red, Color.Green, Color(0xFF448AFF))[c]
    Canvas(Modifier.fillMaxWidth().height(130.dp).padding(horizontal = 24.dp, vertical = 8.dp).pointerInput(c) {
        var point = 0
        detectDragGestures(onDragStart = { point = (it.x / size.width * 4 + 0.5f).toInt().coerceIn(0, 4) }) { change, _ ->
            change.consume()
            val y = (1f - change.position.y / size.height).coerceIn(0f, 1f)
            vm.setAdjustments(latest.copy(curves = latest.curves.toMutableList().also { it[c * 5 + point] = y }))
        }
    }) {
        val pts = List(5) { Offset(size.width * it / 4, size.height * (1 - latest.curves[c * 5 + it])) }
        drawLine(Color.DarkGray, Offset(0f, size.height), Offset(size.width, 0f))
        for (i in 0..3) drawLine(color, pts[i], pts[i + 1], 3f)
        pts.forEach { drawCircle(color, 9f, it) }
    }
    TextButton(onClick = { vm.setAdjustments(latest.copy(curves = com.aiediting.promax2.data.Adjustments().curves)) }) { Text("Reset curves") }
}

@Composable
private fun LutPanel(vm: EditorViewModel) {
    val adj = vm.project.adjustments
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.importLut(it) }
    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import .cube") }
        if (adj.lutPath.isNotEmpty()) TextButton(onClick = { vm.setAdjustments(adj.copy(lutPath = "")) }) { Text("Remove LUT") }
    }
}
