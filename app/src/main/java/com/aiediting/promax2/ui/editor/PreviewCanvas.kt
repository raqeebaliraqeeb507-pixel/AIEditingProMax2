@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiediting.promax2.ui.editor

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
 * The 16:9 / 9:16 canvas. Shows the ExoPlayer video (with the live filter + adjustments),
 * or the photo for image clips, and draws draggable text / sticker / media overlays on top.
 * Sizes match the export renderer, so what you see is what FFmpeg produces.
 */
@Composable
fun PreviewCanvas(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val project = vm.project
    val matrix = remember(project.filter, project.adjustments) {
        ColorLook.previewMatrix(project.filter, project.adjustments)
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
    ) {
        val canvasW = constraints.maxWidth.toFloat()
        val canvasH = constraints.maxHeight.toFloat()

        val current = clip
        if (current == null) {
            Text(
                "Tap + to add video or photos",
                color = EditorColors.TextSecondary,
                modifier = Modifier.align(Alignment.Center)
            )
        } else if (current.isImage) {
            AsyncImage(
                model = current.uri,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = matrix?.let { ColorFilter.colorMatrix(ComposeColorMatrix(it.array)) },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { vm.player.setVideoTextureView(it) }
                },
                update = { tv ->
                    // Only touch the layer when the look really changed.
                    val marker: Any = paint ?: NoPaint
                    if (tv.tag !== marker) {
                        tv.tag = marker
                        if (paint == null) tv.setLayerType(View.LAYER_TYPE_NONE, null)
                        else tv.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
                    }
                },
                onRelease = { tv -> vm.player.clearVideoTextureView(tv) },
                modifier = Modifier
                    .align(Alignment.Center)
                    .aspectRatio(vm.videoAspect)
            )
        }

        val visibleOverlays by remember {
            derivedStateOf {
                val ph = vm.playheadMs
                vm.project.overlays.filter { ph >= it.startMs && ph < it.endMs }
            }
        }
        visibleOverlays.forEach { o -> key(o.id) { OverlayView(vm, o, canvasW, canvasH) } }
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
    val dragModifier = Modifier
        .pointerInput(o.id) { detectTapGestures { vm.select(Track.OVERLAY, o.id) } }
        .pointerInput(o.id) {
            detectDragGestures(onDragStart = { vm.select(Track.OVERLAY, o.id) }) { change, drag: Offset ->
                change.consume()
                vm.moveOverlay(o.id, drag.x / canvasW, drag.y / canvasH)
            }
        }
    val frame = if (selected) Modifier.border(1.5.dp, EditorColors.Cyan, RoundedCornerShape(4.dp)) else Modifier

    CenteredAt(o.posX, o.posY) {
        when (o.kind) {
            OverlayKind.TEXT -> Text(
                text = o.label,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = with(density) { (canvasH * OverlayRenderer.TEXT_HEIGHT_FRACTION).toSp() },
                    shadow = Shadow(Color.Black, Offset.Zero, with(density) { (canvasH * 0.006f) })
                ),
                modifier = Modifier.then(frame).padding(4.dp).then(dragModifier)
            )
            OverlayKind.STICKER -> Text(
                text = o.label,
                style = TextStyle(fontSize = with(density) { (canvasH * OverlayRenderer.STICKER_HEIGHT_FRACTION).toSp() }),
                modifier = Modifier.then(frame).padding(4.dp).then(dragModifier)
            )
            OverlayKind.MEDIA -> AsyncImage(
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
}
