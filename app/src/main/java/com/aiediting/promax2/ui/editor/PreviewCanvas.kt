@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.aiediting.promax2.ui.editor
import androidx.compose.material3.Button
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.atan2
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.aiediting.promax2.data.ClipTransition
import com.aiediting.promax2.data.VideoClip
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.util.PreviewFx
import kotlinx.coroutines.delay
import kotlin.random.Random
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.ColorLook
import com.aiediting.promax2.util.OverlayRenderer
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix
private val NoPaint = Any()
/**
* The 16:9 / 9:16 canvas. Shows the ExoPlayer video (with the live filter, adjustments, effect and
* AI-enhance look), or the photo for image clips, and draws draggable text / sticker / media overlays.
* Also hosts the AI-enhance scan animation, the Before/After label and the tool-feedback toast.
*/
@Composable
fun PreviewCanvas(vm: EditorViewModel, modifier: Modifier = Modifier) {
val project = vm.project
val enhanceOn = project.aiEnhance && !vm.showBefore
val denoiseOn = project.aiDenoise && !vm.showBefore
val matrix = remember(project.filter, project.adjustments, enhanceOn, denoiseOn) {
ColorLook.previewMatrix(project.filter, project.adjustments, enhanceOn, denoiseOn)
}
val fx = remember(project.effect, enhanceOn, denoiseOn) {
PreviewFx.build(project.effect, enhanceOn, denoiseOn)
}
// Derived so the canvas only recomposes when the clip actually changes, not on every playhead tick.
val clip by remember { derivedStateOf { vm.currentVideoClip } }
val paint = remember(matrix) {
matrix?.let { m -> Paint().apply { colorFilter = ColorMatrixColorFilter(m) } }
}
BoxWithConstraints(
modifier
.aspectRatio(project.aspect.ratio)
.background(Color.Black)
.clipToBounds()
.pointerInput(Unit) { detectTapGestures { vm.clearSelection() } }
.pointerInput(Unit) {
    detectTransformGestures { _, pan, zoom, turn ->
        vm.transformSelected(pan.x / size.width, pan.y / size.height, zoom, turn)
    }
}
) {
val canvasW = constraints.maxWidth.toFloat()
val canvasH = constraints.maxHeight.toFloat()
val current = clip
val progress by remember {
    derivedStateOf {
        val c = vm.currentVideoClip
        val i = vm.project.videoClips.indexOfFirst { it.id == c?.id }
        if (c == null || i < 0 || c.transition == ClipTransition.NONE) 1f
        else ((vm.playheadMs - vm.videoOffsets[i]).toFloat() / c.transitionMs.coerceAtLeast(1)).coerceIn(0f, 1f)
    }
}
val kind = current?.transition ?: ClipTransition.NONE
Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = fx }) {
    if (current == null) {
        Text("Tap + to add video or photos", color = EditorColors.TextSecondary,
            modifier = Modifier.align(Alignment.Center))
    } else {
        Box(Modifier.fillMaxSize().graphicsLayer {
            // Read the playhead here so animation only redraws the layer.
            val start = vm.videoOffsets.getOrElse(vm.project.videoClips.indexOfFirst { it.id == current.id }) { 0L }
            val pose = current.poseAt((vm.playheadMs - start).coerceIn(0L, current.durationMs))
            val s = if (kind == ClipTransition.ZOOM_IN) 0.6f + 0.4f * progress else 1f
            scaleX = s * pose.scale; scaleY = s * pose.scale
            translationX = (pose.posX - 0.5f) * size.width
            translationY = (pose.posY - 0.5f) * size.height
            rotationZ = pose.rotationDeg
            alpha = pose.opacity
        }) {
            Oriented(current, canvasW, canvasH) {
                if (current.isImage) {
                    AsyncImage(model = current.uri, contentDescription = null, contentScale = ContentScale.Fit,
                        colorFilter = matrix?.let { ColorFilter.colorMatrix(ComposeColorMatrix(it.array)) },
                        modifier = Modifier.fillMaxSize())
                } else {
                    AndroidView(
                        factory = { ctx -> TextureView(ctx).also { vm.player.setVideoTextureView(it) } },
                        update = { tv ->
                            val marker: Any = paint ?: NoPaint
                            if (tv.tag !== marker) {
                                tv.tag = marker
                                if (paint == null) tv.setLayerType(View.LAYER_TYPE_NONE, null)
                                else tv.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
                            }
                        },
                        onRelease = { tv -> vm.player.clearVideoTextureView(tv) },
                        modifier = Modifier.align(Alignment.Center).aspectRatio(vm.videoAspect)
                    )
                }
                if (current.cutout.removeBg) {
                    val start = vm.videoOffsets.getOrElse(project.videoClips.indexOfFirst { it.id == current.id }) { 0L }
                    CutoutImage(current.cutout,
                        { current.trimStartMs + ((vm.playheadMs - start).coerceAtLeast(0L) * current.speed).toLong() },
                        true, matrix?.let { ColorFilter.colorMatrix(ComposeColorMatrix(it.array)) },
                        Modifier.fillMaxSize().background(Color.Black))
                }
            }
        }
        if (progress < 1f) {
            val prev = project.videoClips.getOrNull(project.videoClips.indexOfFirst { it.id == current.id } - 1)
            when (kind) {
                ClipTransition.FADE ->
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - progress)))
                ClipTransition.DISSOLVE, ClipTransition.WIPE_LEFT -> Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { alpha = if (kind == ClipTransition.DISSOLVE) 1f - progress else 1f }
                        .drawWithContent {
                            val right = if (kind == ClipTransition.WIPE_LEFT) size.width * (1f - progress) else size.width
                            clipRect(right = right) { this@drawWithContent.drawContent() }
                        }
                        .background(Color.Black)
                ) {
                    if (prev != null) Oriented(prev, canvasW, canvasH) {
                        AsyncImage(
                            model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                                .data(prev.uri)
                                .apply { if (!prev.isImage) videoFrameMillis((prev.trimEndMs - 100).coerceAtLeast(0)) }
                                .build(),
                            contentDescription = null, contentScale = ContentScale.Fit,
                            colorFilter = matrix?.let { ColorFilter.colorMatrix(ComposeColorMatrix(it.array)) },
                            modifier = Modifier.fillMaxSize())
                    }
                }
                else -> Unit
            }
        }
    }
}
// Effects that are drawn on top of the picture.
if (project.effect == EffectPreset.VIGNETTE) {
Box(
Modifier.fillMaxSize().background(
Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))
)
)
}
if (project.effect == EffectPreset.GRAIN) GrainOverlay()
val visibleOverlays by remember {
derivedStateOf {
val ph = vm.playheadMs
vm.project.overlays.filter { ph >= it.startMs && ph < it.endMs }
}
}
visibleOverlays.forEach { o -> key(o.id) { OverlayView(vm, o, canvasW, canvasH) } }
// Live status badges.
val speed = current?.takeIf { !it.isImage }?.speed ?: 1f
if (speed != 1f) CanvasBadge("⏱ ${speed}x", Modifier.align(Alignment.TopEnd))
if (project.aiEnhance && vm.enhanceStage == EnhanceStage.Done) {
CanvasBadge(
if (vm.showBefore) "BEFORE" else "AFTER · HD ENHANCED",
Modifier.align(Alignment.TopStart),
if (vm.showBefore) Color(0xCC444444) else Color(0xCC138A87)
)
} else if (project.aiEnhance) {
CanvasBadge("✨ HD", Modifier.align(Alignment.TopStart), Color(0xCC138A87))
}
vm.toolFx?.let { f -> key(f.id) { ToolFxToast(f.label) } }
if (vm.enhanceStage == EnhanceStage.Scanning) EnhanceScanOverlay(vm.enhanceProgress)
vm.cutoutProgress?.let { p ->
    EnhanceScanOverlay(p, vm.cutoutStep)
    Button(onClick = { vm.cancelCutout() }, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
        Text("Cancel")
    }
}
}
}
@Composable
private fun CanvasBadge(text: String, modifier: Modifier, bg: Color = Color(0xAA000000)) {
Text(
text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
modifier = modifier.padding(8.dp).background(bg, RoundedCornerShape(6.dp))
.padding(horizontal = 7.dp, vertical = 3.dp)
)
}
@Composable
private fun GrainOverlay() {
var seed by remember { mutableIntStateOf(0) }
LaunchedEffect(Unit) {
while (true) {
delay(90)
seed++
}
}
Canvas(Modifier.fillMaxSize()) {
val rnd = Random(seed)
repeat(260) {
drawCircle(
Color.White.copy(alpha = 0.22f), radius = 1.6f,
center = Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height)
)
}
}
}
@Composable
private fun BoxScope.ToolFxToast(label: String) {
val p = remember { Animatable(0f) }
LaunchedEffect(Unit) { p.animateTo(1f, tween(600)) }
Column(
Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
.background(Color(0xCC000000), RoundedCornerShape(10.dp))
.padding(horizontal = 12.dp, vertical = 6.dp),
horizontalAlignment = Alignment.CenterHorizontally
) {
Text(
if (p.value < 1f) "$label…" else "✓ $label",
color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
)
LinearProgressIndicator(
progress = { p.value }, color = EditorColors.Cyan, trackColor = EditorColors.SurfaceHighest,
modifier = Modifier.width(96.dp).padding(top = 4.dp)
)
}
}
/** Glowing scan line + circular progress + status text shown while AI Enhance is processing. */
@Composable
private fun EnhanceScanOverlay(progress: Float, label: String? = null) {
val t = rememberInfiniteTransition(label = "scan")
val sweep by t.animateFloat(
0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "sweep"
)
val status = label ?: when {
progress < 0.34f -> "Analysing clarity…"
progress < 0.70f -> "Enhancing clarity, sharpness & lighting..."
else -> "Rendering HD detail…"
}
Box(Modifier.fillMaxSize().background(Color(0x66000000))) {
Canvas(Modifier.fillMaxSize()) {
val y = size.height * sweep
drawRect(
Brush.verticalGradient(
listOf(Color.Transparent, EditorColors.Cyan.copy(alpha = 0.45f), Color.Transparent),
startY = y - 90f, endY = y + 90f
)
)
drawLine(EditorColors.Cyan, Offset(0f, y), Offset(size.width, y), strokeWidth = 4f)
}
Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
Box(contentAlignment = Alignment.Center) {
CircularProgressIndicator(
progress = { progress }, color = EditorColors.Cyan,
trackColor = EditorColors.SurfaceHighest, strokeWidth = 4.dp,
modifier = Modifier.size(72.dp)
)
Text("${(progress * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
}
Text(
status, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp)
)
}
}
}
/** Places its children so their *center* is at (fx, fy) fractions of the available space. */
@Composable
private fun CenteredAt(fx: Float, fy: Float, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
Layout(content = content, modifier = modifier.fillMaxSize()) { measurables, c ->
val loose = c.copy(minWidth = 0, minHeight = 0)
val placeables = measurables.map { it.measure(loose) }
layout(c.maxWidth, c.maxHeight) {
placeables.forEach {
it.place(
(fx * c.maxWidth - it.width / 2f).toInt(),
(fy * c.maxHeight - it.height / 2f).toInt()
)
}
}
}
}
@Composable
private fun OverlayView(vm: EditorViewModel, o: OverlayClip, canvasW: Float, canvasH: Float) {
val selected = vm.selection?.id == o.id
val density = LocalDensity.current
val dragModifier = Modifier.pointerInput(o.id) {
    // Select on touch-down; the canvas then drags, pinches and rotates the selection.
    detectTapGestures(onPress = { vm.select(Track.OVERLAY, o.id) })
}
val pose by remember(o) { derivedStateOf { o.poseAt((vm.playheadMs - o.startMs).coerceIn(0L, o.durationMs)) } }
val frame = if (selected) Modifier.border(1.5.dp, EditorColors.Cyan, RoundedCornerShape(4.dp)) else Modifier
val box = remember { arrayOfNulls<LayoutCoordinates>(2) } // 0 = sticker, 1 = handle
CenteredAt(pose.posX, pose.posY) {
Box(Modifier.graphicsLayer { scaleX = pose.scale; scaleY = pose.scale; rotationZ = pose.rotationDeg; alpha = pose.opacity }.onGloballyPositioned { box[0] = it }) {
Box(if (selected) Modifier.padding(14.dp) else Modifier) {
when (o.kind) {
OverlayKind.TEXT -> Text(
text = o.label,
textAlign = TextAlign.Center,
style = TextStyle(
color = if (o.style == 1) Color(0xFFFFE600) else Color.White,
fontWeight = FontWeight.Bold,
fontFamily = if (o.font == 1) androidx.compose.ui.text.font.FontFamily(OverlayRenderer.typefaceFor(1)) else null,
fontSize = with(density) { (canvasH * OverlayRenderer.TEXT_HEIGHT_FRACTION).toSp() },
shadow = if (o.style == 2) Shadow(Color(0xFF00E5FF), Offset.Zero, with(density) { (canvasH * 0.022f) })
else Shadow(Color.Black, Offset.Zero, with(density) { (canvasH * 0.006f) })
),
modifier = Modifier.then(frame).padding(4.dp).then(dragModifier)
)
OverlayKind.STICKER -> Text(
text = o.label,
style = TextStyle(fontSize = with(density) { (canvasH * OverlayRenderer.STICKER_HEIGHT_FRACTION).toSp() }),
modifier = Modifier.then(frame).padding(4.dp).then(dragModifier)
)
OverlayKind.MEDIA -> if (o.cutout.removeBg) CutoutImage(
o.cutout, { (vm.playheadMs - o.startMs).coerceAtLeast(0L) }, false, null,
Modifier.width(with(density) { (canvasW * 0.35f).toDp() }).then(frame).then(dragModifier), ContentScale.FillWidth
) else AsyncImage(
model = o.uri,
contentDescription = null,
contentScale = ContentScale.FillWidth,
modifier = Modifier
.width(with(density) { (canvasW * 0.35f).toDp() })
.then(frame)
.then(dragModifier)
)
}
}
if (selected) {
// Counter-scaled so both buttons keep the same size on screen.
val knob = Modifier.size(28.dp).graphicsLayer { scaleX = 1f / pose.scale; scaleY = 1f / pose.scale }
.background(EditorColors.Cyan, CircleShape)
Box(Modifier.align(Alignment.TopEnd).then(knob).clickable { vm.delete() }, contentAlignment = Alignment.Center) {
Text("×", color = Color.Black, fontSize = 18.sp)
}
Box(
Modifier.align(Alignment.BottomEnd).then(knob)
.onGloballyPositioned { box[1] = it }
.pointerInput(o.id) { detectTapGestures { } }
.pointerInput(o.id) {
detectDragGestures { change, _ ->
change.consume()
val sticker = box[0] ?: return@detectDragGestures
val handle = box[1] ?: return@detectDragGestures
val center = sticker.localToRoot(Offset(sticker.size.width / 2f, sticker.size.height / 2f))
val now = handle.localToRoot(change.position) - center
val before = handle.localToRoot(change.previousPosition) - center
if (before.getDistance() < 1f) return@detectDragGestures
var turn = Math.toDegrees((atan2(now.y, now.x) - atan2(before.y, before.x)).toDouble()).toFloat()
if (turn > 180f) turn -= 360f
if (turn < -180f) turn += 360f
vm.transformOverlay(o.id, 0f, 0f, now.getDistance() / before.getDistance(), turn)
}
},
contentAlignment = Alignment.Center
) { Text("⤡", color = Color.Black, fontSize = 16.sp) }
}
}
}
}

@Composable
private fun Oriented(c: VideoClip, w: Float, h: Float, content: @Composable BoxScope.() -> Unit) {
    val d = LocalDensity.current
    val side = c.rotationDeg % 180 != 0
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            (if (side) with(d) { Modifier.requiredSize(h.toDp(), w.toDp()) } else Modifier.fillMaxSize())
                .graphicsLayer { rotationZ = c.rotationDeg.toFloat(); scaleX = if (c.mirrorH) -1f else 1f },
            content = content
        )
    }
}
