package com.aiediting.promax2.ui.ailab

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.ui.theme.EditorColors
import kotlin.math.roundToInt

@Composable
fun AILabScreen(initialTool: LabTool, onEditVideo: (Uri) -> Unit, onEnhance: (Uri) -> Unit = {}) {
    val vm: AILabViewModel = viewModel()
    var toolIndex by rememberSaveable(initialTool) { mutableIntStateOf(initialTool.ordinal) }
    val tool = LabTool.values()[toolIndex]

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("AI Lab", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LabTool.values().forEach { t ->
                val sel = t == tool
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(EditorColors.Surface)
                        .border(
                            if (sel) 2.dp else 1.dp,
                            if (sel) EditorColors.Cyan else EditorColors.Outline,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(enabled = !vm.running) { toolIndex = t.ordinal }
                        .padding(12.dp)
                ) {
                    Text(t.title, color = if (sel) EditorColors.Cyan else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(t.subtitle, color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        when (tool) {
            LabTool.STEERING -> SteeringPanel(vm)
            LabTool.PHOTO_TO_VIDEO -> PhotoToVideoPanel(vm)
            LabTool.ENHANCE -> EnhancePanel(vm, onEnhance)
        }

        JobStatus(vm, onEditVideo)
    }
}

// ---------------------------------------------------------------------------------------------
//  Steering wheel
// ---------------------------------------------------------------------------------------------

@Composable
private fun SteeringPanel(vm: AILabViewModel) {
    var slot by remember { androidx.compose.runtime.mutableStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) if (slot == 0) vm.photoA = uri else vm.photoB = uri
    }

    Text(
        "Pick one or two photos. With two, photo 1 spins out and photo 2 spins in. With one, it spins in, holds, and spins out.",
        color = EditorColors.TextSecondary, fontSize = 12.sp
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PhotoSlot("Photo 1", vm.photoA, Modifier.weight(1f), onPick = { slot = 0; picker.launch(arrayOf("image/*")) }, onClear = null)
        PhotoSlot(
            "Photo 2 (optional)", vm.photoB, Modifier.weight(1f),
            onPick = { slot = 1; picker.launch(arrayOf("image/*")) },
            onClear = { vm.photoB = null }
        )
    }

    LabeledSlider("Hold time", "${"%.1f".format(vm.holdSec)} s", vm.holdSec, 1f..4f, 0) { vm.holdSec = it }
    LabeledSlider("Motion blur", "${vm.blurFrames} frames", vm.blurFrames.toFloat(), 3f..11f, 3) {
        val v = it.roundToInt()
        vm.blurFrames = if (v % 2 == 0) v + 1 else v
    }

    ChipRow("Spins") {
        (1..3).forEach { n ->
            LabChip("$n", vm.turns == n) { vm.turns = n }
        }
    }
    ChipRow("Direction") {
        LabChip("Clockwise", vm.clockwise) { vm.clockwise = true }
        LabChip("Counter-clockwise", !vm.clockwise) { vm.clockwise = false }
    }
    ChipRow("Canvas") {
        AspectRatio.values().forEach { a -> LabChip(a.label, vm.aspect == a) { vm.aspect = a } }
    }
    ChipRow("Quality") {
        listOf(ExportResolution.P720, ExportResolution.P1080).forEach { r ->
            LabChip(r.label, vm.resolution == r) { vm.resolution = r }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Prompt-driven motion on the photo", color = Color.White, fontSize = 14.sp)
            Text(
                "Free and on-device. Rain, snow, sparks, zoom, shake, neon… are added to the photo before it spins.",
                color = EditorColors.TextSecondary, fontSize = 11.sp
            )
        }
        Switch(
            checked = vm.useAiMotion, onCheckedChange = { vm.useAiMotion = it },
            colors = SwitchDefaults.colors(checkedTrackColor = EditorColors.Cyan, checkedThumbColor = Color.Black)
        )
    }
    if (vm.useAiMotion) {
        OutlinedTextField(
            value = vm.aiPrompt, onValueChange = { vm.aiPrompt = it },
            label = { Text("Motion prompt (optional)") },
            placeholder = { Text("rain, slow zoom in, neon glow") },
            modifier = Modifier.fillMaxWidth()
        )
        PromptChips { vm.aiPrompt = (vm.aiPrompt + " " + it).trim() }
    }

    GenerateButton(vm, "Generate transition") { vm.generateSteering() }
}

// ---------------------------------------------------------------------------------------------
//  Photo to Video
// ---------------------------------------------------------------------------------------------

@Composable
private fun PhotoToVideoPanel(vm: AILabViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.singlePhoto = uri
    }
    Text(
        "Turns one photo into a 5-second video, free and fully on your phone. Describe the motion and every effect you mention is combined: steering turn, rain, snow, fire sparks, zoom in/out, camera walk/pan, shake, slow-mo, cinematic glow, neon, sad/dark mood.",
        color = EditorColors.TextSecondary, fontSize = 12.sp
    )
    PhotoSlot(
        "Photo", vm.singlePhoto, Modifier.width(180.dp),
        onPick = { picker.launch(arrayOf("image/*")) },
        onClear = { vm.singlePhoto = null }
    )
    OutlinedTextField(
        value = vm.singlePrompt, onValueChange = { vm.singlePrompt = it },
        label = { Text("Describe the motion") },
        placeholder = { Text("rain, slow zoom out, cinematic glow, sad dark mood") },
        modifier = Modifier.fillMaxWidth()
    )
    PromptChips { vm.singlePrompt = (vm.singlePrompt + " " + it).trim() }
    GenerateButton(vm, "Generate video") { vm.generatePhotoToVideo() }
}

// ---------------------------------------------------------------------------------------------
//  AI Enhance Video
// ---------------------------------------------------------------------------------------------

@Composable
private fun EnhancePanel(vm: AILabViewModel, onEnhance: (Uri) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.enhanceMedia = uri
    }
    Text(
        "Pick a video or photo. The editor opens with a live scan, then applies sharpness, contrast, " +
            "brightness and HD clarity, with a Before / After toggle and one-tap save.",
        color = EditorColors.TextSecondary, fontSize = 12.sp
    )
    PhotoSlot(
        "Video or photo", vm.enhanceMedia, Modifier.width(180.dp),
        onPick = { picker.launch(arrayOf("video/*", "image/*")) },
        onClear = { vm.enhanceMedia = null }
    )
    Button(
        onClick = {
            val uri = vm.enhanceMedia
            if (uri == null) picker.launch(arrayOf("video/*", "image/*")) else onEnhance(uri)
        },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
    ) {
        Text(
            if (vm.enhanceMedia == null) "Choose video or photo" else "AI Enhance Video",
            fontWeight = FontWeight.Bold, fontSize = 16.sp
        )
    }
}

// ---------------------------------------------------------------------------------------------
//  Shared pieces
// ---------------------------------------------------------------------------------------------

@Composable
private fun PhotoSlot(label: String, uri: Uri?, modifier: Modifier, onPick: () -> Unit, onClear: (() -> Unit)?) {
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(14.dp))
                .background(EditorColors.Surface)
                .border(1.dp, EditorColors.Outline, RoundedCornerShape(14.dp))
                .clickable { onPick() },
            contentAlignment = Alignment.Center
        ) {
            if (uri == null) {
                Icon(Icons.Filled.AddPhotoAlternate, label, tint = EditorColors.Cyan, modifier = Modifier.size(36.dp))
            } else {
                AsyncImage(
                    model = uri, contentDescription = label,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                )
                if (onClear != null) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.align(Alignment.TopEnd).size(32.dp).background(Color(0x99000000), RoundedCornerShape(16.dp))
                    ) { Icon(Icons.Filled.Close, "Remove", tint = Color.White, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun LabeledSlider(
    label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>,
    steps: Int, onChange: (Float) -> Unit
) {
    Column {
        Row {
            Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = EditorColors.TextSecondary, fontSize = 12.sp)
        }
        Slider(
            value = value, onValueChange = onChange, valueRange = range, steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = EditorColors.Cyan, activeTrackColor = EditorColors.Cyan,
                inactiveTrackColor = EditorColors.SurfaceHighest
            )
        )
    }
}

@Composable
private fun ChipRow(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun LabChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(text) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
            selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
        )
    )
}

@Composable
private fun GenerateButton(vm: AILabViewModel, text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = !vm.running,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = EditorColors.Cyan, contentColor = Color.Black,
            disabledContainerColor = EditorColors.SurfaceHighest
        )
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}

@Composable
private fun PromptChips(onAdd: (String) -> Unit) {
    val ideas = listOf(
        "steering turn", "rain", "snow", "fire sparks", "zoom in", "zoom out", "camera walk",
        "shake", "slow-mo", "cinematic glow", "neon", "sad dark mood"
    )
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ideas) { idea -> LabChip("+ $idea", false) { onAdd(idea) } }
    }
}

/** Live "watch it being made" stage: latest rendered frame, laser scan beam, percentage and step text. */
@Composable
private fun GenerationStage(vm: AILabViewModel) {
    val t = rememberInfiniteTransition(label = "beam")
    val beam by t.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Reverse), label = "y"
    )
    val pct = (vm.progress.coerceIn(0f, 1f) * 100f).toInt()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(EditorColors.Surface).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth(if (vm.outputAspect > 1f) 0.9f else 0.6f).aspectRatio(vm.outputAspect)
                .clip(RoundedCornerShape(14.dp)).background(Color.Black)
                .border(1.dp, EditorColors.Cyan.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
        ) {
            val frame = vm.previewFrame
            if (frame != null) {
                Image(bitmap = frame, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                AsyncImage(
                    model = vm.stageSource, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                )
            }
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height * beam
                drawRect(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, EditorColors.Cyan.copy(alpha = 0.5f), Color.Transparent),
                        startY = y - 120f, endY = y + 120f
                    )
                )
                drawLine(Color.White, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f)
                drawLine(EditorColors.Cyan, Offset(0f, y), Offset(size.width, y), strokeWidth = 8f, alpha = 0.55f)
            }
            Text(
                "$pct%", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.Center)
                    .background(Color(0x66000000), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
        LinearProgressIndicator(
            progress = { vm.progress.coerceIn(0f, 1f) }, color = EditorColors.Cyan, trackColor = EditorColors.SurfaceHighest,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
        Text(
            vm.status, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp)
        )
        if (vm.detected.isNotEmpty()) {
            Text(
                "Effects: " + vm.detected.joinToString(" · "),
                color = EditorColors.Cyan, fontSize = 12.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.padding(top = 10.dp)) {
            Text("Cancel", color = EditorColors.Danger)
        }
    }
}

@Composable
private fun JobStatus(vm: AILabViewModel, onEditVideo: (Uri) -> Unit) {
    val context = LocalContext.current

    if (vm.running) GenerationStage(vm)

    vm.error?.let {
        Text(
            it, color = EditorColors.Danger, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(EditorColors.Surface).padding(12.dp)
        )
    }

    vm.resultUri?.let { uri ->
        if (vm.resultDraft) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(EditorColors.Surface).padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Your video is ready", color = Color.White, fontWeight = FontWeight.SemiBold)
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoURI(uri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                start()
                            }
                        }
                    },
                    modifier = Modifier.padding(top = 10.dp)
                        .fillMaxWidth(if (vm.outputAspect > 1f) 0.9f else 0.6f)
                        .aspectRatio(vm.outputAspect).clip(RoundedCornerShape(12.dp))
                )
                Text(vm.status, color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Button(
                        onClick = {
                            vm.exportDraft {
                                android.widget.Toast.makeText(context, "Saved to Movies/AIEditingProMax2", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                    ) { Text("Export Video", fontWeight = FontWeight.Bold) }
                    OutlinedButton(onClick = { vm.exportDraft { onEditVideo(it) } }) {
                        Text("Open in Editor", color = EditorColors.Cyan)
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(EditorColors.Surface).padding(14.dp)
            ) {
                Text("Your video is ready", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(vm.status, color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    OutlinedButton(onClick = { open(context, uri, false) }) { Text("Play", color = EditorColors.Cyan) }
                    OutlinedButton(onClick = { open(context, uri, true) }) { Text("Share", color = EditorColors.Cyan) }
                    Button(
                        onClick = { onEditVideo(uri) },
                        colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                    ) { Text("Edit") }
                }
            }
        }
    }
}

private fun open(context: Context, uri: Uri, share: Boolean) {
    try {
        if (share) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share video"))
        } else {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "No app available to handle this", android.widget.Toast.LENGTH_SHORT).show()
    }
}
