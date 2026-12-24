package com.aiediting.promax2.ui.editor
import com.aiediting.promax2.ui.editor.StickerPanel
import androidx.compose.material.icons.filled.ArrowBack
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.util.OverlayRenderer
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.VideoStable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.Manifest
import androidx.compose.runtime.produceState
import coil.compose.AsyncImage
import com.aiediting.promax2.util.OnlineLibrary
import java.io.File
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.material.icons.filled.*
import com.aiediting.promax2.data.ClipTransition
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.theme.EditorColors
import kotlinx.coroutines.launch
private enum class Tool(val label: String, val icon: ImageVector) {
EDIT("Edit", Icons.Filled.ContentCut),
AUDIO("Audio", Icons.Filled.MusicNote),
TEXT("Text", Icons.Filled.TextFields),
STICKERS("Stickers", Icons.Filled.EmojiEmotions),
OVERLAY("Overlay", Icons.Filled.Layers),
EFFECTS("Effects", Icons.Filled.AutoAwesome),
FILTERS("Filters", Icons.Filled.FilterVintage),
AI("AI Tools", Icons.Filled.AutoFixHigh),
PRO_FX("Pro FX", Icons.Filled.AutoAwesome),
ADJUST("Adjust", Icons.Filled.Tune)
}
private data class TextDialogState(val editId: String?, val initial: String)
private val EMOJIS = listOf(
"😀", "😂", "😍", "😎", "🥳", "🔥", "❤️", "💯", "✨", "🎉", "👍", "👏",
"🙌", "💥", "⭐", "🌈", "🎵", "🎬", "📸", "🚀", "🌸", "☀️", "🌙", "👑"
)
@Composable
fun EditorScreen(
projectId: String,
initialAction: String?,
onClose: () -> Unit,
onOpenAiLab: () -> Unit
) {
val context = LocalContext.current
val app = context.applicationContext as Application
// Own the ViewModel per editor session: leaving the editor clears it, which releases ExoPlayer,
// the audio players and the 30 Hz tick loop. (Activity scope would keep them alive forever.)
val owner = remember(projectId) {
object : ViewModelStoreOwner {
override val viewModelStore = ViewModelStore()
}
}
DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
val vm: EditorViewModel = viewModel(
viewModelStoreOwner = owner, key = projectId, factory = EditorViewModel.Factory(app, projectId)
)
val snackbar = remember { SnackbarHostState() }
val scope = rememberCoroutineScope()
var toolIndex by rememberSaveable { mutableIntStateOf(-1) }
var speedOpen by rememberSaveable { mutableStateOf(false) }
var fullscreen by rememberSaveable { mutableStateOf(false) }
var textDialog by remember { mutableStateOf<TextDialogState?>(null) }
var showPublish by remember { mutableStateOf(false) }
var startActionDone by rememberSaveable { mutableStateOf(false) }
var templateBanner by rememberSaveable { mutableStateOf(initialAction == "PLAY_TEMPLATE") }
LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
vm.pause()
vm.saveNow()
}
val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addMedia(it) }
val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
if (uri != null) vm.addAudio(uri)
}
val overlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
if (uri != null) vm.addMediaOverlay(uri)
}
val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
if (!text.isNullOrBlank()) vm.handleVoiceCommand(text)
}
val pickMedia = { mediaPicker.launch(arrayOf("video/*", "image/*")) }
val pickAudio = { audioPicker.launch(arrayOf("audio/*")) }
val pickOverlay = { overlayPicker.launch(arrayOf("video/*", "image/*")) }
val startVoice = {
try {
voiceLauncher.launch(
Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
.putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: split, delete, speed 2x, add text hello…")
)
} catch (e: ActivityNotFoundException) {
scope.launch { snackbar.showSnackbar("No speech recognizer found on this device") }
}
}
LaunchedEffect(Unit) {
if (!startActionDone) {
startActionDone = true
when (initialAction) {
"CAPTIONS" -> vm.openCaptionDialog()
"MAGIC" -> { kotlinx.coroutines.delay(400); vm.magicEdit() }
"VOICE" -> startVoice()
"ENHANCE" -> {
kotlinx.coroutines.delay(500)
vm.runAiEnhance()
}
"PLAY_TEMPLATE" -> {
kotlinx.coroutines.delay(400)
vm.playTemplatePreview()
}
}
}
}
val leave = {
vm.pause()
vm.saveNow()
onClose()
}
BackHandler(enabled = !fullscreen) { if (toolIndex >= 0) toolIndex = -1 else leave() }
Scaffold(
containerColor = EditorColors.Background,
snackbarHost = { SnackbarHost(snackbar) }
) { pad ->
Box(Modifier.padding(pad).fillMaxSize()) {
Column(Modifier.fillMaxSize().background(EditorColors.Background)) {
TopBar(vm, onClose = leave, onMagic = { vm.magicEdit() }, onPost = {
if (vm.project.videoClips.isEmpty()) {
scope.launch { snackbar.showSnackbar("Add a clip before posting a template") }
} else {
vm.pause()
showPublish = true
}
})
if (templateBanner) {
TemplateResultBanner(
vm = vm,
onReplay = { vm.playTemplatePreview() },
onFullscreen = { fullscreen = true },
onExport = { vm.pause(); vm.startExport() },
onDismiss = { templateBanner = false }
)
}
if (vm.enhanceStage == EnhanceStage.Done && vm.project.aiEnhance) {
EnhanceResultBar(
vm = vm,
onExport = { vm.pause(); vm.startExport() },
onKeep = { vm.acceptEnhance() }
)
}
Box(
Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
contentAlignment = Alignment.Center
) {
if (!fullscreen) PreviewCanvas(vm)
if (!fullscreen) TextBoxLayer(vm)
if (!fullscreen) VoiceFab(vm)
}
ControlsRow(vm, onFullscreen = { fullscreen = true })
OpacityRow(vm)
TimelinePanel(
vm = vm,
onAddMedia = { pickMedia() },
onAddAudio = { pickAudio() },
modifier = Modifier.fillMaxWidth().height(196.dp)
)
ToolArea(
vm = vm,
toolIndex = toolIndex,
onToolIndex = { toolIndex = it; speedOpen = false },
speedOpen = speedOpen,
onSpeedOpen = { speedOpen = it },
onAddMedia = { pickMedia() },
onAddAudio = { pickAudio() },
onAddOverlay = { pickOverlay() },
onAddText = { textDialog = TextDialogState(null, "") },
onEditText = {
vm.selectedOverlay?.takeIf { it.kind == OverlayKind.TEXT }
?.let { textDialog = TextDialogState(it.id, it.label) }
?: scope.launch { snackbar.showSnackbar("Select a text layer on the timeline first") }
},
onVoice = { startVoice() },
onOpenAiLab = { vm.pause(); vm.saveNow(); onOpenAiLab() }
)
}
vm.busy?.let { BusyOverlay(it) }
}
}
textDialog?.let { d ->
TextEntryDialog(
initial = d.initial,
title = if (d.editId == null) "Add text" else "Edit text",
onDismiss = { textDialog = null },
onConfirm = { text ->
if (d.editId == null) vm.addText(text) else vm.editText(d.editId, text)
textDialog = null
}
)
}
ExportDialogs(vm)
CaptionDialog(vm)
CutoutDialog(vm)
val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
val exporting = vm.exportState is ExportUi.Running
LaunchedEffect(exporting) {
    if (exporting && android.os.Build.VERSION.SDK_INT >= 33) notify.launch("android.permission.POST_NOTIFICATIONS")
}
if (showPublish) PublishTemplateDialog(vm, onDismiss = { showPublish = false })
if (fullscreen) {
val activity = context.findActivity()
DisposableEffect(Unit) {
val previous = activity?.requestedOrientation
if (vm.project.aspect == AspectRatio.LANDSCAPE) {
activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}
onDispose {
activity?.requestedOrientation = previous ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
}
Dialog(
onDismissRequest = { fullscreen = false },
properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
) {
Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
PreviewCanvas(vm)
TextBoxLayer(vm)
Row(
Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
horizontalArrangement = Arrangement.spacedBy(24.dp),
verticalAlignment = Alignment.CenterVertically
) {
PlayButton(vm)
IconButton(onClick = { fullscreen = false }) {
Icon(Icons.Filled.FullscreenExit, "Exit fullscreen", tint = Color.White)
}
}
}
}
}
}
/** After AI Enhance: Before / After toggle plus direct export. */
@Composable
private fun EnhanceResultBar(vm: EditorViewModel, onExport: () -> Unit, onKeep: () -> Unit) {
Row(
Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
.background(EditorColors.SurfaceHigh, RoundedCornerShape(12.dp))
.padding(horizontal = 8.dp, vertical = 4.dp),
verticalAlignment = Alignment.CenterVertically,
horizontalArrangement = Arrangement.spacedBy(6.dp)
) {
Text("✨ AI Enhance", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
Spacer(Modifier.weight(1f))
FilterChip(
selected = vm.showBefore, onClick = { vm.updateShowBefore(true) },
label = { Text("Before", fontSize = 12.sp) }, colors = chipColors()
)
FilterChip(
selected = !vm.showBefore, onClick = { vm.updateShowBefore(false) },
label = { Text("After", fontSize = 12.sp) }, colors = chipColors()
)
Button(
onClick = onExport,
contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
) { Text("Save", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
TextButton(onClick = onKeep) { Text("Keep", color = Color.White, fontSize = 12.sp) }
}
}
/** Shown after "Use Template": summarises what the template applied, with Replay / Export. */
@Composable
private fun TemplateResultBanner(
vm: EditorViewModel,
onReplay: () -> Unit,
onFullscreen: () -> Unit,
onExport: () -> Unit,
onDismiss: () -> Unit
) {
val p = vm.project
val speeds = p.videoClips.filter { !it.isImage && it.speed != 1f }.map { it.speed }.distinct()
val text = p.overlays.firstOrNull { it.kind == OverlayKind.TEXT }?.label
val applied = buildList {
if (speeds.isNotEmpty()) add("Speed ${speeds.joinToString("/") { "${it}x" }}")
if (p.filter != com.aiediting.promax2.data.FilterPreset.NONE) add("${p.filter.label} filter")
if (text != null) add("Text \"$text\"")
if (p.beatMarkersMs.isNotEmpty()) add("${p.beatMarkersMs.size} beats")
}
Row(
Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
.background(EditorColors.SurfaceHigh, RoundedCornerShape(12.dp))
.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
verticalAlignment = Alignment.CenterVertically
) {
Column(Modifier.weight(1f)) {
Text("Template applied · ${p.name}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
if (applied.isNotEmpty()) {
Text(applied.joinToString(" · "), color = EditorColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
}
}
TextButton(onClick = onReplay) { Text("Replay", color = EditorColors.Cyan, fontSize = 12.sp) }
TextButton(onClick = onFullscreen) { Text("Full", color = Color.White, fontSize = 12.sp) }
TextButton(onClick = onExport) { Text("Export", color = EditorColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Dismiss", tint = EditorColors.TextSecondary) }
}
}
// ---------------------------------------------------------------------------------------------
//  Top bar, controls
// ---------------------------------------------------------------------------------------------
@Composable
private fun TopBar(vm: EditorViewModel, onClose: () -> Unit, onMagic: () -> Unit, onPost: () -> Unit) {
var menu by remember { mutableStateOf(false) }
Row(
Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
verticalAlignment = Alignment.CenterVertically
) {
IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
Button(
    onClick = onMagic,
    modifier = Modifier.height(32.dp),
    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C4DFF), contentColor = Color.White),
    shape = RoundedCornerShape(8.dp)
) {
    Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(16.dp))
    Spacer(Modifier.width(4.dp))
    Text("Magic", maxLines = 1, fontSize = 13.sp, fontWeight = FontWeight.Bold)
}
Spacer(Modifier.weight(1f))
Box {
Row(
Modifier
.clip(RoundedCornerShape(8.dp))
.background(EditorColors.SurfaceHigh)
.clickable { menu = true }
.padding(horizontal = 12.dp, vertical = 8.dp),
verticalAlignment = Alignment.CenterVertically
) {
Text(vm.project.resolution.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
Icon(Icons.Filled.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(18.dp))
}
DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
ExportResolution.values().forEach { r ->
DropdownMenuItem(
text = {
Text(
r.label,
color = if (r == vm.project.resolution) EditorColors.Cyan else Color.White
)
},
onClick = { vm.setResolution(r); menu = false }
)
}
DropdownMenuItem(
text = { Text("Post as template", color = Color.White) },
onClick = { menu = false; onPost() }
)
}
}
Spacer(Modifier.width(8.dp))
Button(
onClick = { vm.startExport() },
modifier = Modifier.height(32.dp),
contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black),
shape = CircleShape
) { Text("Export", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
}
}
@Composable
private fun TimeLabel(vm: EditorViewModel) {
Text(
"${formatTime(vm.playheadMs)} / ${formatTime(vm.project.videoDurationMs)}",
color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium
)
}
@Composable
private fun PlayButton(vm: EditorViewModel) {
Box(
Modifier.size(44.dp).clip(CircleShape).background(Color.White).clickable { vm.togglePlay() },
contentAlignment = Alignment.Center
) {
Icon(
if (vm.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
if (vm.isPlaying) "Pause" else "Play",
tint = Color.Black, modifier = Modifier.size(28.dp)
)
}
}
@Composable
private fun OpacityRow(vm: EditorViewModel) {
val value = vm.selectedOpacity ?: return
Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
Text("Opacity ${(value * 100).toInt()}%", color = Color.White, fontSize = 11.sp, modifier = Modifier.width(88.dp))
Slider(value = value, onValueChange = { vm.setOpacity(it) }, modifier = Modifier.weight(1f).height(28.dp))
}
}
@Composable
private fun ControlsRow(vm: EditorViewModel, onFullscreen: () -> Unit) {
Row(
Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
verticalAlignment = Alignment.CenterVertically
) {
Box(Modifier.weight(1f)) { TimeLabel(vm) }
IconButton(onClick = { vm.undo() }, enabled = vm.canUndo) {
Icon(Icons.Filled.Undo, "Undo", tint = if (vm.canUndo) Color.White else Color(0xFF555555))
}
PlayButton(vm)
IconButton(onClick = { vm.toggleKeyframe() }, enabled = vm.canKeyframe) {
val on = vm.hasKeyframeAtPlayhead
Text(if (on) "◆" else "◇", fontSize = 20.sp, color = when {
on -> EditorColors.Cyan
vm.canKeyframe -> Color.White
else -> Color(0xFF555555)
}, modifier = Modifier.semantics { contentDescription = if (on) "Remove keyframe" else "Add keyframe" })
}
IconButton(onClick = { vm.redo() }, enabled = vm.canRedo) {
Icon(Icons.Filled.Redo, "Redo", tint = if (vm.canRedo) Color.White else Color(0xFF555555))
}
Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
IconButton(onClick = onFullscreen) { Icon(Icons.Filled.Fullscreen, "Fullscreen", tint = Color.White) }
}
}
}
// ---------------------------------------------------------------------------------------------
//  Bottom tool area
// ---------------------------------------------------------------------------------------------
@Composable
internal fun ToolButton(
icon: ImageVector,
label: String,
modifier: Modifier = Modifier,
enabled: Boolean = true,
active: Boolean = false,
onClick: () -> Unit
) {
val tint = when {
!enabled -> Color(0xFF555555)
active -> EditorColors.Cyan
else -> Color.White
}
Column(
modifier
.width(68.dp)
.clip(RoundedCornerShape(8.dp))
.clickable(enabled = enabled, onClick = onClick)
.padding(vertical = 8.dp),
horizontalAlignment = Alignment.CenterHorizontally
) {
Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
Spacer(Modifier.height(4.dp))
Text(label, color = tint, fontSize = 10.sp, maxLines = 1)
}
}
private val EMOJI_WORDS = listOf(
"smile happy خوش", "laugh lol ہنسی", "love پیار", "cool", "party", "fire آگ", "heart دل", "100",
"sparkle چمک", "celebrate جشن", "like thumbs", "clap تالی", "hooray", "boom", "star ستارہ", "rainbow",
"music گانا", "movie فلم", "camera کیمرہ", "rocket", "flower پھول", "sun سورج", "moon چاند", "crown تاج"
)
private fun offlineEmojis(query: String): List<String> {
val q = query.trim().lowercase()
return EMOJIS.filterIndexed { i, _ -> q in EMOJI_WORDS[i] }.ifEmpty { EMOJIS }
}
/** Empty on no network or no match, so the panel falls back to emojis. */
private suspend fun searchIcons(query: String): List<String> = withContext(Dispatchers.IO) {
runCatching {
val url = "https://api.iconify.design/search?limit=32&prefixes=noto,twemoji,fluent-emoji-flat&query=" +
URLEncoder.encode(query, "UTF-8")
val conn = URL(url).openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }
val icons = JSONObject(conn.getInputStream().bufferedReader().use { it.readText() }).getJSONArray("icons")
List(icons.length()) { icons.getString(it) }
}.getOrDefault(emptyList())
}
@Composable
private fun ToolArea(
vm: EditorViewModel,
toolIndex: Int,
onToolIndex: (Int) -> Unit,
speedOpen: Boolean,
onSpeedOpen: (Boolean) -> Unit,
onAddMedia: () -> Unit,
onAddAudio: () -> Unit,
onAddOverlay: () -> Unit,
onAddText: () -> Unit,
onEditText: () -> Unit,
onVoice: () -> Unit,
onOpenAiLab: () -> Unit
) {
Column(
Modifier.fillMaxWidth().background(EditorColors.Surface).padding(top = 2.dp)
) {
if (toolIndex >= 0) {
val tool = Tool.values()[toolIndex]
Row(verticalAlignment = Alignment.CenterVertically) {
IconButton(onClick = {
when {
speedOpen -> onSpeedOpen(false)
tool == Tool.PRO_FX -> onToolIndex(Tool.EFFECTS.ordinal)
else -> onToolIndex(-1)
}
}) { Icon(Icons.Filled.ArrowBack, "Back", tint = Color.White) }
Box(Modifier.weight(1f)) {
when (tool) {
Tool.EDIT -> if (speedOpen) SpeedPanel(vm) else EditPanel(vm, onAddMedia) { onSpeedOpen(true) }
Tool.AUDIO -> AudioPanel(vm, onAddAudio)
Tool.TEXT -> TextPanel(vm, onAddText, onEditText)
Tool.STICKERS -> StickerLibrary(vm) {
    AudioExtras(vm) StickerPanel(vm) }
Tool.OVERLAY -> OverlayPanel(vm, onAddOverlay)
Tool.EFFECTS -> EffectsPanel(vm) { onToolIndex(Tool.PRO_FX.ordinal) }
Tool.FILTERS -> FiltersPanel(vm)
Tool.AI -> AiPanel(vm, onVoice, onOpenAiLab)
Tool.PRO_FX -> ProFxPanel(vm)
Tool.ADJUST -> AdjustTabs(vm) { AdjustPanel(vm) }
}
}
}
} else {
QuickBar(vm) { onToolIndex(it.ordinal) }
}
Spacer(Modifier.height(6.dp))
}
}
/** Main bar. Everything else lives in a sub-bar. */
@Composable
private fun QuickBar(vm: EditorViewModel, open: (Tool) -> Unit) {
    ToolRow {
        fun tool(icon: ImageVector, label: String, run: () -> Unit) = item { ToolButton(icon, label) { run() } }
        tool(Icons.Filled.ContentCut, "Edit") { open(Tool.EDIT) }
        tool(Icons.Filled.MusicNote, "Audio") { open(Tool.AUDIO) }
        tool(Icons.Filled.TextFields, "Text") { open(Tool.TEXT) }
        tool(Icons.Filled.AutoAwesome, "Effects") { open(Tool.EFFECTS) }
        tool(Icons.Filled.Layers, "Overlay") { open(Tool.OVERLAY) }
        tool(Icons.Filled.ClosedCaption, "Captions") { vm.openCaptionDialog() }
        tool(Icons.Filled.Palette, "Filters") { open(Tool.FILTERS) }
        tool(Icons.Filled.Contrast, "Adjust") { open(Tool.ADJUST) }
        tool(Icons.Filled.EmojiEmotions, "Stickers") { open(Tool.STICKERS) }
        tool(Icons.Filled.SmartToy, "AI Tools") { open(Tool.AI) }
        tool(Icons.Filled.AspectRatio, "Ratio") { vm.toggleAspect() }
    }
}

@Composable
internal fun ToolRow(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
LazyRow(
contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
content = content
)
}
@Composable
private fun EditPanel(vm: EditorViewModel, onAddMedia: () -> Unit, onSpeed: () -> Unit) {
ToolRow {
item { ToolButton(Icons.Filled.ContentCut, "Split") { vm.split() } }
item { ToolButton(Icons.Filled.Speed, "Speed") { onSpeed() } }
item {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(Icons.Filled.Animation, "Transition") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ClipTransition.values().forEach { t ->
                DropdownMenuItem(text = { Text(t.label) }, onClick = { open = false; vm.setTransition(t) })
            }
        }
    }
}
item { ToolButton(Icons.Filled.Person, "Remove BG") { vm.removeBackground() } }
item { ToolButton(Icons.Filled.RotateRight, "Rotate") { vm.rotateClip() } }
item { ToolButton(Icons.Filled.Flip, "Mirror") { vm.mirrorClip() } }
item { ToolButton(Icons.Filled.FastRewind, "Reverse") { vm.reverseClip() } }
item { ToolButton(Icons.Filled.AcUnit, "Freeze") { vm.freezeFrame() } }
item { ToolButton(Icons.Filled.Diamond, "Keyframe") { vm.toggleKeyframe() } }
item { ToolButton(Icons.Filled.SkipPrevious, "Trim left") { vm.trimAtPlayhead(left = true) } }
item { ToolButton(Icons.Filled.SkipNext, "Trim right") { vm.trimAtPlayhead(left = false) } }
item { ToolButton(Icons.Filled.ContentCopy, "Duplicate") { vm.duplicate() } }
item { ToolButton(Icons.Filled.Add, "Add clip") { onAddMedia() } }
item { ToolButton(Icons.Filled.Delete, "Delete") { vm.delete() } }
item { StabilizeButton(vm) }
item { TrackingButton(vm) }
}
}
@Composable
private fun SpeedPanel(vm: EditorViewModel) {
val current = (vm.selectedVideoClip ?: vm.currentVideoClip)?.speed ?: 1f
ToolRow {
items(SPEEDS) { s ->
FilterChip(
selected = s == current,
onClick = { vm.setSpeed(s) },
label = { Text("${s}x") },
modifier = Modifier.padding(horizontal = 4.dp),
colors = chipColors()
)
}
}
}
@Composable
private fun AudioPanel(vm: EditorViewModel, onAddAudio: () -> Unit) {
var settings by remember { mutableStateOf(false) }
var extra by remember { mutableStateOf("") }
val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) vm.startVoiceover()
}
if (settings) SoundDialog(vm) { settings = false }
Column {
if (extra == "duck") DuckingPanel(vm)
if (extra == "music") MusicLibrary(vm)
ToolRow {
item { ToolButton(Icons.Filled.VolumeDown, "Ducking", active = vm.project.autoDuck) { extra = if (extra == "duck") "" else "duck" } }
item { ToolButton(Icons.Filled.LibraryMusic, "Library") { extra = if (extra == "music") "" else "music" } }
item {
    ToolButton(if (vm.recording) Icons.Filled.Stop else Icons.Filled.Mic, if (vm.recording) "Stop" else "Voiceover") {
        if (vm.recording) vm.stopVoiceover() else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
}
item { ToolButton(Icons.Filled.Tune, "Volume/Fade") { settings = true } }
item { ToolButton(Icons.Filled.GraphicEq, "Voice FX") { settings = true } }
item { ToolButton(Icons.Filled.MusicNote, "Add sound") { onAddAudio() } }
item { ToolButton(Icons.Filled.ContentCut, "Split") { vm.split() } }
item { ToolButton(Icons.Filled.ContentCopy, "Duplicate") { vm.duplicate() } }
item { ToolButton(Icons.Filled.Delete, "Delete") { vm.delete() } }
item { ToolButton(Icons.Filled.GraphicEq, "Beat marker") { vm.toggleBeatAtPlayhead() } }
item { ToolButton(Icons.Filled.AutoAwesome, "Auto beats") { vm.autoBeats() } }
item { ToolButton(Icons.Filled.SkipPrevious, "Prev beat") { vm.seekBeat(false) } }
item { ToolButton(Icons.Filled.SkipNext, "Next beat") { vm.seekBeat(true) } }
item {
ToolButton(Icons.Filled.Close, "Clear beats", enabled = vm.project.beatMarkersMs.isNotEmpty()) { vm.clearBeats() }
}
}
}
}
@Composable
private fun TextPanel(vm: EditorViewModel, onAddText: () -> Unit, onEditText: () -> Unit) {
var style by remember { mutableStateOf(false) }
var extra by remember { mutableStateOf("") }
val selected = vm.selectedOverlay?.takeIf { it.kind == OverlayKind.TEXT }
Column {
if (style && selected != null) TextStylePanel(vm, selected)
if (extra == "anim" && selected != null) TextAnimPanel(vm, selected)
if (extra == "font" && selected != null) FontLibrary(vm, selected)
ToolRow {
item { ToolButton(Icons.Filled.Animation, "Animation") {
if (selected == null) vm.announce("Select a text layer first") else extra = if (extra == "anim") "" else "anim"
} }
item { ToolButton(Icons.Filled.FontDownload, "Font") {
if (selected == null) vm.announce("Select a text layer first") else extra = if (extra == "font") "" else "font"
} }
item { ToolButton(Icons.Filled.Palette, "Style") {
if (selected == null) vm.announce("Select a text layer first") else style = !style
} }
item { ToolButton(Icons.Filled.TextFields, "Add text") { onAddText() } }
item { ToolButton(Icons.Filled.Edit, "Edit text") { onEditText() } }
item { ToolButton(Icons.Filled.Diamond, if (vm.hasKeyframeAtPlayhead) "Remove key" else "Add keyframe") { vm.toggleKeyframe() } }
item { ToolButton(Icons.Filled.RecordVoiceOver, "Text to speech") { vm.textToSpeech() } }
item { ToolButton(Icons.Filled.ClosedCaption, "Auto captions") { vm.openCaptionDialog() } }
item { ToolButton(Icons.Filled.ContentCut, "Split") { vm.split() } }
item { ToolButton(Icons.Filled.ContentCopy, "Duplicate") { vm.duplicate() } }
item { ToolButton(Icons.Filled.Delete, "Delete") { vm.delete() } }
}
}
}
@Composable
private fun StickerPanel(vm: EditorViewModel) {
val app = LocalContext.current.applicationContext as Application
var query by rememberSaveable { mutableStateOf("") }
var icons by remember { mutableStateOf(emptyList<String>()) }
LaunchedEffect(query) {
icons = emptyList()
if (query.trim().length < 2) return@LaunchedEffect
delay(400)
icons = searchIcons(query.trim())
}
Column {
OutlinedTextField(
value = query, onValueChange = { query = it }, singleLine = true,
placeholder = { Text("Search stickers") },
modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
)
ToolRow {
items(icons, key = { it }) { id ->
val file by produceState<File?>(null, id) { value = runCatching { OnlineLibrary.icon(app, id) }.getOrNull() }
Box(
Modifier.padding(horizontal = 4.dp).size(48.dp).clip(RoundedCornerShape(10.dp))
.background(EditorColors.SurfaceHigh).clickable { vm.addIconSticker(id) }.padding(6.dp)
) { AsyncImage(model = file, contentDescription = id) }
}
items(if (icons.isEmpty()) offlineEmojis(query) else emptyList()) { e ->
Box(
Modifier
.padding(horizontal = 4.dp)
.size(48.dp)
.clip(RoundedCornerShape(10.dp))
.background(EditorColors.SurfaceHigh)
.clickable { vm.addSticker(e) },
contentAlignment = Alignment.Center
) { Text(e, fontSize = 26.sp) }
}
}
}
}
@Composable
private fun OverlayPanel(vm: EditorViewModel, onAddOverlay: () -> Unit) {
ToolRow {
item { ToolButton(Icons.Filled.Layers, "Add overlay") { onAddOverlay() } }
item { ToolButton(Icons.Filled.Diamond, if (vm.hasKeyframeAtPlayhead) "Remove key" else "Add keyframe") { vm.toggleKeyframe() } }
item { ToolButton(Icons.Filled.ContentCut, "Split") { vm.split() } }
item { ToolButton(Icons.Filled.ContentCopy, "Duplicate") { vm.duplicate() } }
item { ToolButton(Icons.Filled.Delete, "Delete") { vm.delete() } }
}
}
@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
containerColor = EditorColors.SurfaceHigh,
labelColor = Color.White,
selectedContainerColor = EditorColors.Cyan,
selectedLabelColor = Color.Black
)
@Composable
private fun EffectsPanel(vm: EditorViewModel, onProFx: () -> Unit) {
Column {
ToolRow {
item { ToolButton(Icons.Filled.Bolt, "Pro FX") { onProFx() } }
item {
FilterChip(selected = vm.project.bokeh, onClick = { vm.toggleBokeh() }, label = { Text("Lens · BG blur") },
modifier = Modifier.padding(horizontal = 4.dp), colors = chipColors())
}
items(EffectPreset.values().toList()) { e ->
FilterChip(
selected = vm.project.effect == e,
onClick = { vm.setEffect(e) },
label = { Text(e.label) },
modifier = Modifier.padding(horizontal = 4.dp),
colors = chipColors()
)
}
}
Text(
"Video effects. Lens blur keeps people sharp and blurs the background.",
color = EditorColors.TextSecondary, fontSize = 11.sp,
modifier = Modifier.padding(start = 14.dp, top = 6.dp)
)
}
}
private fun swatch(f: FilterPreset): Color = when (f) {
FilterPreset.NONE -> Color(0xFF666666)
FilterPreset.VIVID -> Color(0xFFE040FB)
FilterPreset.WARM -> Color(0xFFFF9800)
FilterPreset.COOL -> Color(0xFF29B6F6)
FilterPreset.MONO -> Color(0xFF212121)
FilterPreset.VINTAGE -> Color(0xFF8D6E63)
}
@Composable
private fun FiltersPanel(vm: EditorViewModel) {
ToolRow {
items(FilterPreset.values().toList()) { f ->
val selected = vm.project.filter == f
Column(
Modifier
.padding(horizontal = 5.dp)
.clickable { vm.setFilter(f) },
horizontalAlignment = Alignment.CenterHorizontally
) {
Box(
Modifier
.size(56.dp)
.clip(RoundedCornerShape(10.dp))
.background(swatch(f))
.then(if (selected) Modifier.border(2.dp, EditorColors.Cyan, RoundedCornerShape(10.dp)) else Modifier)
)
Text(
f.label, fontSize = 11.sp,
color = if (selected) EditorColors.Cyan else Color.White,
modifier = Modifier.padding(top = 4.dp)
)
}
}
}
}
@Composable
private fun AiPanel(vm: EditorViewModel, onVoice: () -> Unit, onOpenAiLab: () -> Unit) {
ToolRow {
item {
ToolButton(Icons.Filled.AutoFixHigh, "AI Enhance", active = vm.project.aiEnhance) {
if (vm.project.aiEnhance) vm.disableEnhance() else vm.runAiEnhance()
}
}
item {
ToolButton(Icons.Filled.GraphicEq, "Denoise", active = vm.project.aiDenoise) {
vm.setAiDenoise(!vm.project.aiDenoise)
}
}
item { ToolButton(Icons.Filled.ClosedCaption, "Auto captions") { vm.openCaptionDialog() } }
item { ToolButton(Icons.Filled.Mic, "Voice edit") { onVoice() } }
item { ToolButton(Icons.Filled.RotateRight, "Steering wheel") { onOpenAiLab() } }
}
}
@Composable
private fun AdjustPanel(vm: EditorViewModel) {
val adj = vm.project.adjustments
Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
AdjustSlider("Highlights", adj.highlights, -1f..1f) { vm.setAdjustments(adj.copy(highlights = it)) }
AdjustSlider("Shadows", adj.shadows, -1f..1f) { vm.setAdjustments(adj.copy(shadows = it)) }
AdjustSlider("Temperature", adj.temperature, -1f..1f) { vm.setAdjustments(adj.copy(temperature = it)) }
AdjustSlider("Tint", adj.tint, -1f..1f) { vm.setAdjustments(adj.copy(tint = it)) }
AdjustSlider("Brightness", adj.brightness, -0.5f..0.5f) { vm.setAdjustments(adj.copy(brightness = it)) }
AdjustSlider("Contrast", adj.contrast, 0.5f..1.5f) { vm.setAdjustments(adj.copy(contrast = it)) }
AdjustSlider("Saturation", adj.saturation, 0f..2f) { vm.setAdjustments(adj.copy(saturation = it)) }
TextButton(
onClick = { vm.setAdjustments(com.aiediting.promax2.data.Adjustments()) },
enabled = !adj.isNeutral
) { Text("Reset", color = if (adj.isNeutral) Color(0xFF555555) else EditorColors.Cyan) }
}
}
@Composable
private fun AdjustSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
Row(verticalAlignment = Alignment.CenterVertically) {
Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(78.dp))
Slider(
value = value.coerceIn(range.start, range.endInclusive),
onValueChange = onChange,
valueRange = range,
modifier = Modifier.weight(1f).height(32.dp),
colors = SliderDefaults.colors(
thumbColor = EditorColors.Cyan,
activeTrackColor = EditorColors.Cyan,
inactiveTrackColor = EditorColors.SurfaceHighest
)
)
Text(
String.format(java.util.Locale.US, "%.2f", value),
color = EditorColors.TextSecondary, fontSize = 11.sp,
modifier = Modifier.width(40.dp)
)
}
}
// ---------------------------------------------------------------------------------------------
//  Dialogs
// ---------------------------------------------------------------------------------------------
@Composable
private fun BusyOverlay(message: String) {
Box(
Modifier
.fillMaxSize()
.background(Color(0xAA000000))
.pointerInput(Unit) { detectTapGestures { } },
contentAlignment = Alignment.Center
) {
Column(horizontalAlignment = Alignment.CenterHorizontally) {
CircularProgressIndicator(color = EditorColors.Cyan)
Text(message, color = Color.White, modifier = Modifier.padding(top = 12.dp))
}
}
}
@Composable
private fun TextEntryDialog(initial: String, title: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
var text by remember { mutableStateOf(initial) }
AlertDialog(
onDismissRequest = onDismiss,
containerColor = EditorColors.SurfaceHigh,
title = { Text(title, color = Color.White) },
text = {
OutlinedTextField(
value = text,
onValueChange = { text = it },
placeholder = { Text("Enter text") },
minLines = 1,
maxLines = 4
)
},
confirmButton = {
TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
Text("OK", color = EditorColors.Cyan)
}
},
dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Color.White) } }
)
}
@Composable
private fun ExportDialogs(vm: EditorViewModel) {
val context = LocalContext.current
when (val st = vm.exportState) {
ExportUi.Idle -> Unit
is ExportUi.Running -> AlertDialog(
onDismissRequest = {},
containerColor = EditorColors.SurfaceHigh,
title = { Text("Exporting ${vm.project.resolution.label}", color = Color.White) },
text = {
Column {
LinearProgressIndicator(
progress = { st.progress },
color = EditorColors.Cyan,
trackColor = EditorColors.SurfaceHighest,
modifier = Modifier.fillMaxWidth()
)
Text(
"${(st.progress * 100).toInt()}%  No watermark. Keep the app open while rendering.",
color = EditorColors.TextSecondary, fontSize = 12.sp,
modifier = Modifier.padding(top = 10.dp)
)
}
},
confirmButton = {
TextButton(onClick = { vm.cancelExport() }) { Text("Cancel", color = EditorColors.Danger) }
}
)
is ExportUi.Done -> AlertDialog(
onDismissRequest = { vm.dismissExport() },
containerColor = EditorColors.SurfaceHigh,
title = { Text("Export complete", color = Color.White) },
text = { Text("Saved to Movies/AIEditingProMax2 in your gallery. 100% watermark-free.", color = EditorColors.TextSecondary) },
confirmButton = {
TextButton(onClick = {
openVideo(context, st.uri, share = false)
}) { Text("Play", color = EditorColors.Cyan) }
},
dismissButton = {
Row {
TextButton(onClick = { openVideo(context, st.uri, share = true) }) {
Text("Share", color = EditorColors.Cyan)
}
TextButton(onClick = { vm.dismissExport() }) { Text("Close", color = Color.White) }
}
}
)
is ExportUi.Failed -> AlertDialog(
onDismissRequest = { vm.dismissExport() },
containerColor = EditorColors.SurfaceHigh,
title = { Text("Export failed", color = Color.White) },
text = { Text(st.message, color = EditorColors.TextSecondary, fontSize = 12.sp) },
confirmButton = { TextButton(onClick = { vm.dismissExport() }) { Text("Close", color = EditorColors.Cyan) } }
)
}
}
private fun openVideo(context: Context, uri: android.net.Uri, share: Boolean) {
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
private tailrec fun Context.findActivity(): Activity? = when (this) {
is Activity -> this
is ContextWrapper -> baseContext.findActivity()
else -> null
}

@Composable
private fun StabilizeButton(vm: EditorViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(Icons.Filled.VideoStable, "Stabilize") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val current = (vm.selectedVideoClip ?: vm.currentVideoClip)?.stabilize ?: 0
            listOf("Off", "Recommended", "Most stable").forEachIndexed { level, label ->
                DropdownMenuItem(
                    text = { Text(if (level == current) "✓ $label" else label) },
                    onClick = { open = false; vm.setStabilize(level) }
                )
            }
        }
    }
}

@Composable
private fun TrackingButton(vm: EditorViewModel) {
    var open by remember { mutableStateOf(false) }
    ToolButton(Icons.Filled.CenterFocusStrong, "Tracking") { open = true }
    if (open) TrackingDialog(vm) { open = false }
}

/** Text -> Style -> Background tab. */
@Composable
private fun TextStylePanel(vm: EditorViewModel, o: OverlayClip) {
    fun set(color: Int = o.bgColor, opacity: Float = o.bgOpacity, radius: Float = o.bgRadius) =
        vm.setTextBackground(o.id, color, opacity, radius)
    Column(Modifier.padding(horizontal = 14.dp)) {
        TabRow(selectedTabIndex = 0) { Tab(selected = true, onClick = {}, text = { Text("Background") }) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf(0xFF000000, 0xFFFFFFFF, 0xFFE53935, 0xFFFFEB3B, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA).forEach { c ->
                Box(
                    Modifier.padding(4.dp).size(26.dp).clip(CircleShape).background(Color(c))
                        .border(2.dp, if (o.bgColor == c.toInt()) EditorColors.Cyan else Color.Gray, CircleShape)
                        .clickable { set(color = c.toInt(), opacity = if (o.bgOpacity == 0f) 0.8f else o.bgOpacity) }
                )
            }
        }
        AdjustSlider("Opacity", o.bgOpacity, 0f..1f) { set(opacity = it) }
        AdjustSlider("Corner radius", o.bgRadius, 0f..1f) { set(radius = it) }
    }
}

/** Draws boxed text with the export renderer on top of the canvas, so preview matches the PNG. */
@Composable
private fun TextBoxLayer(vm: EditorViewModel) {
    val context = LocalContext.current
    val ph = vm.playheadMs
    val boxed = vm.project.overlays.filter {
        it.kind == OverlayKind.TEXT && (it.bgOpacity > 0f || it.customRender) && ph >= it.startMs && ph < it.endMs
    }
    if (boxed.isEmpty()) return
    BoxWithConstraints(Modifier.aspectRatio(vm.project.aspect.ratio).clipToBounds()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        boxed.forEach { o ->
            key(o.id) {
                val anim = o.animAt(ph - o.startMs)
                val chars = OverlayRenderer.visibleChars(o.label, anim.reveal)
                val image = remember(o.label, o.style, o.font, o.fontName, o.bgColor, o.bgOpacity, o.bgRadius, chars, w, h) {
                    OverlayRenderer.renderBitmap(o.copy(posX = 0.5f, posY = 0.5f), w, h, anim.reveal).asImageBitmap()
                }
                val pose = o.poseAt(ph - o.startMs)
                Image(image, null, Modifier.fillMaxSize().graphicsLayer {
                    translationX = (pose.posX - 0.5f) * w
                    translationY = (pose.posY - 0.5f + anim.dy) * h
                    scaleX = pose.scale
                    scaleY = pose.scale
                    rotationZ = pose.rotationDeg
                    alpha = pose.opacity * anim.alpha
                })
            }
        }
    }
}
