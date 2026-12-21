package com.aiediting.promax2.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.aiediting.promax2.ai.CaptionPreset
import com.aiediting.promax2.ai.CaptionStyle
import com.aiediting.promax2.ui.theme.EditorColors

private val QUICK_COMMANDS = listOf(
    "Cinematic look", "Smooth slow motion", "Beat sync cuts", "Auto captions",
    "Background blur", "Beat flash", "HD clarity"
)

/** Floating mic (Android SpeechRecognizer) with a typed-command bar as fallback. */
@Composable
fun BoxScope.VoiceFab(vm: EditorViewModel) {
    val context = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    var barOpen by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        } else null
    }
    DisposableEffect(recognizer) {
        onDispose { runCatching { recognizer?.destroy() } }
    }

    fun run(cmd: String) {
        val c = cmd.trim()
        if (c.isNotEmpty()) vm.handleVoiceCommand(c)
        text = ""
    }

    fun startListening() {
        val r = recognizer
        if (r == null) {
            barOpen = true
            vm.announce("Speech recognition unavailable. Type a command instead.")
            return
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) {
                listening = false
                barOpen = true
                vm.announce(
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        "Didn't catch that. Try again or type it."
                    else "Voice unavailable. Type a command instead."
                )
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (heard.isNullOrBlank()) { barOpen = true } else run(heard)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        runCatching { r.startListening(intent) }.onFailure {
            listening = false
            barOpen = true
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else {
            barOpen = true
            vm.announce("Mic permission denied. Type a command instead.")
        }
    }

    fun onMic() {
        if (listening) {
            runCatching { recognizer?.stopListening() }
            return
        }
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) startListening() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    if (barOpen) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xE6101010), RoundedCornerShape(14.dp))
                .padding(8.dp)
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(QUICK_COMMANDS) { c ->
                    FilterChip(
                        selected = false, onClick = { run(c) }, label = { Text(c, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = EditorColors.SurfaceHigh, labelColor = Color.White
                        )
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("Type: cinematic look, split, speed 2x…", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { run(text) }, enabled = text.isNotBlank()) {
                    Icon(Icons.Filled.Send, "Run command", tint = if (text.isNotBlank()) EditorColors.Cyan else Color.Gray)
                }
                IconButton(onClick = { barOpen = false }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            }
        }
    } else {
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 6.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { barOpen = true },
                containerColor = EditorColors.SurfaceHigh, contentColor = Color.White
            ) { Icon(Icons.Filled.Keyboard, "Type a command") }
            FloatingActionButton(
                onClick = { onMic() },
                shape = CircleShape,
                containerColor = if (listening) Color(0xFFEF5350) else EditorColors.Cyan,
                contentColor = Color.Black,
                elevation = FloatingActionButtonDefaults.elevation()
            ) { Icon(Icons.Filled.Mic, if (listening) "Listening, tap to stop" else "Voice command") }
        }
    }
}

/** Script + style presets for Auto Captions. */
@Composable
fun CaptionDialog(vm: EditorViewModel) {
    if (!vm.captionDialog) return
    var preset by remember { mutableStateOf(CaptionPreset.ENGLISH) }
    var style by remember { mutableStateOf(CaptionStyle.POP) }
    val chips = FilterChipDefaults.filterChipColors(
        containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
        selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
    )
    AlertDialog(
        onDismissRequest = { vm.captionDialog = false },
        containerColor = EditorColors.SurfaceHigh,
        title = { Text("Auto Captions", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Script", color = EditorColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CaptionPreset.values().forEach { p ->
                        FilterChip(selected = preset == p, onClick = { preset = p }, label = { Text(p.label, fontSize = 12.sp) }, colors = chips)
                    }
                }
                Text("Style", color = EditorColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CaptionStyle.values().forEach { s ->
                        FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.label, fontSize = 12.sp) }, colors = chips)
                    }
                }
                Text(
                    "Uses your speech-to-text key (Me > AI Settings). Roman Urdu is an automatic approximation of the Urdu transcript.",
                    color = EditorColors.TextSecondary, fontSize = 11.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.captionDialog = false; vm.autoCaptions(preset, style) }) {
                Text("Generate", color = EditorColors.Cyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = { vm.captionDialog = false }) { Text("Cancel", color = Color.White) } }
    )
}

/** The Pro FX quick bar. Everything here is free and exports without a watermark. */
@Composable
internal fun ProFxPanel(vm: EditorViewModel) {
    Column {
        ToolRow {
            item { ToolButton(Icons.Filled.AutoAwesome, "Magic Edit") { vm.magicEdit() } }
            item { ToolButton(Icons.Filled.SlowMotionVideo, "Smooth slow-mo", active = vm.project.smoothSlowMo) { vm.smoothSlowMo() } }
            item { ToolButton(Icons.Filled.BlurOn, "BG blur", active = vm.project.bokeh) { vm.toggleBokeh() } }
            item {
                ToolButton(Icons.Filled.AutoFixHigh, "HD enhance", active = vm.project.aiEnhance) {
                    if (vm.project.aiEnhance) vm.disableEnhance() else vm.runAiEnhance()
                }
            }
            item { ToolButton(Icons.Filled.FlashOn, "Beat flash", active = vm.project.beatFlash) { vm.toggleBeatFlash() } }
            item { ToolButton(Icons.Filled.SwapHoriz, "Transitions", active = vm.project.transitions) { vm.toggleTransitions() } }
        }
        Text(
            "All Pro FX are free. Slow-mo, blur, flash and transitions render into the export (no watermark).",
            color = EditorColors.TextSecondary, fontSize = 11.sp,
            modifier = Modifier.padding(start = 14.dp, top = 4.dp)
        )
    }
}
