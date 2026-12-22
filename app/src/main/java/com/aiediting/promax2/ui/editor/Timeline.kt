package com.aiediting.promax2.ui.editor

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.rotate
import com.aiediting.promax2.data.OverlayKeyframe
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.aiediting.promax2.data.AudioClip
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.WaveformExtractor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val MIN_DP_PER_SEC = 6f
private const val MAX_DP_PER_SEC = 400f
private const val TILE_DP = 56f
private val VIDEO_H = 56.dp
private val AUDIO_H = 34.dp
private val LANE_H = 26.dp

// ---------------------------------------------------------------------------------------------
//  A horizontally "scrolled" track: items are placed at (startPx - scroll) during the placement
//  phase only, so scrubbing never re-composes or re-measures the clips.
// ---------------------------------------------------------------------------------------------

private data class TrackItemData(val startPx: Int, val widthPx: Int, val yPx: Int = 0, val heightPx: Int = -1)

private class TrackItemModifier(val data: TrackItemData) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = data
}

private fun Modifier.trackItem(startPx: Int, widthPx: Int, yPx: Int = 0, heightPx: Int = -1): Modifier =
    this.then(TrackItemModifier(TrackItemData(startPx, widthPx, yPx, heightPx)))

@Composable
private fun TrackLayout(modifier: Modifier, scrollPx: () -> Float, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val placed = measurables.map { m ->
            val d = (m.parentData as? TrackItemData) ?: TrackItemData(0, constraints.maxWidth)
            val h = if (d.heightPx > 0) d.heightPx else constraints.maxHeight
            val w = d.widthPx.coerceIn(1, 200_000)
            m.measure(Constraints.fixed(w, h)) to d
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val s = scrollPx()
            placed.forEach { (p, d) -> p.place((d.startPx - s).toInt(), d.yPx) }
        }
    }
}

private class Scale(val pxPerMs: Float, val dpPerMs: Float, val winStart: Long, val winEnd: Long)

// ---------------------------------------------------------------------------------------------
//  Panel
// ---------------------------------------------------------------------------------------------

@Composable
fun TimelinePanel(
    vm: EditorViewModel,
    onAddMedia: () -> Unit,
    onAddAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var dpPerSec by rememberSaveable { mutableFloatStateOf(70f) }

    BoxWithConstraints(
        modifier
            .background(EditorColors.Background)
            .clipToBounds()
    ) {
        val viewportPx = constraints.maxWidth.toFloat()
        val project = vm.project
        val totalSec = (project.totalDurationMs / 1000f).coerceAtLeast(1f)

        // Keep every clip narrower than Compose's maximum layout width.
        val maxDp = (150_000f / density.density / totalSec).coerceIn(MIN_DP_PER_SEC * 2, MAX_DP_PER_SEC)
        val dps = dpPerSec.coerceIn(MIN_DP_PER_SEC, maxDp)
        val dpPerMs = dps / 1000f
        val pxPerMs = dpPerMs * density.density

        val pxPerMsState = rememberUpdatedState(pxPerMs)
        val maxDpState = rememberUpdatedState(maxDp)
        val dpPerSecState = rememberUpdatedState(dps)

        val halfViewMs = (viewportPx / 2f / pxPerMs).toLong() + 1
        val q = max(halfViewMs / 2, 400L)
        val bucket by remember(q) { derivedStateOf { vm.playheadMs / q } }
        val scale = Scale(
            pxPerMs = pxPerMs,
            dpPerMs = dpPerMs,
            winStart = bucket * q - halfViewMs - 2 * q,
            winEnd = bucket * q + halfViewMs + 3 * q
        )

        val scrollPx: () -> Float = { vm.playheadMs * pxPerMsState.value - viewportPx / 2f }

        Column(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { vm.clearSelection() } }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (abs(zoom - 1f) > 0.002f) {
                            dpPerSec = (dpPerSecState.value * zoom).coerceIn(MIN_DP_PER_SEC, maxDpState.value)
                        }
                        if (pan.x != 0f) vm.scrubBy(-pan.x / pxPerMsState.value)
                    }
                }
                .verticalScroll(rememberScrollState())
        ) {
            TimeRuler(vm, pxPerMs, Modifier.fillMaxWidth().height(22.dp))
            Box(Modifier.height(4.dp))
            VideoTrack(vm, scale, scrollPx, onAddMedia)
            Box(Modifier.height(4.dp))
            AudioTrack(vm, scale, scrollPx, onAddAudio)
            Box(Modifier.height(4.dp))
            OverlayTrack(vm, scale, scrollPx)
            Box(Modifier.height(16.dp))
        }

        // Fixed white playhead in the center.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White)
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = 14.dp)
                .size(9.dp)
                .background(Color.White, CircleShape)
        )
    }
}

// ---------------------------------------------------------------------------------------------
//  Ruler
// ---------------------------------------------------------------------------------------------

@Composable
private fun TimeRuler(vm: EditorViewModel, pxPerMs: Float, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = remember { TextStyle(fontSize = 9.sp, color = Color(0xFF9A9A9A)) }
    Canvas(modifier) {
        val center = size.width / 2f
        val ph = vm.playheadMs
        val leftMs = ph - center / pxPerMs
        val rightMs = ph + center / pxPerMs
        val steps = longArrayOf(100, 200, 500, 1000, 2000, 5000, 10000, 30000, 60000, 120000, 300000, 600000)
        val step = steps.firstOrNull { it * pxPerMs >= 80f } ?: steps.last()
        val minor = (step / 5).coerceAtLeast(1)
        val end = vm.project.totalDurationMs + step
        var t = (floor(max(0f, leftMs) / minor) * minor).toLong()
        while (t <= rightMs && t <= end) {
            val x = center + (t - ph) * pxPerMs
            val major = t % step == 0L
            val len = if (major) 10.dp.toPx() else 5.dp.toPx()
            drawLine(
                Color(0xFF5A5A5A), Offset(x, size.height - len), Offset(x, size.height), strokeWidth = 1f
            )
            if (major) {
                val label = if (step < 1000) "${formatTime(t)}.${(t % 1000) / 100}" else formatTime(t)
                // Measure ourselves and draw the finished layout. The drawText(text) overload derives its
                // max width from (canvas width - x), which goes negative near the right edge and throws.
                val layout = measurer.measure(label, style)
                val left = x + 3.dp.toPx()
                if (left + layout.size.width > 0f && left < size.width) {
                    drawText(layout, topLeft = Offset(left, 1.dp.toPx()))
                }
            }
            t += minor
        }
        // Beat markers
        vm.project.beatMarkersMs.forEach { b ->
            if (b >= leftMs - 50 && b <= rightMs + 50) {
                drawCircle(Color(0xFF25F4EE), radius = 3.dp.toPx(), center = Offset(center + (b - ph) * pxPerMs, size.height - 3.dp.toPx()))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
//  Video track
// ---------------------------------------------------------------------------------------------

@Composable
private fun VideoTrack(vm: EditorViewModel, s: Scale, scrollPx: () -> Float, onAddMedia: () -> Unit) {
    val clips = vm.project.videoClips
    val offsets = vm.videoOffsets
    val density = LocalDensity.current
    TrackLayout(Modifier.fillMaxWidth().height(VIDEO_H), scrollPx) {
        clips.forEachIndexed { i, c ->
            key(c.id) {
                VideoClipItem(
                    vm, c, offsets[i], s,
                    Modifier.trackItem((offsets[i] * s.pxPerMs).toInt(), max(4, (c.durationMs * s.pxPerMs).toInt() - 2))
                )
            }
        }
        val addX = (vm.project.videoDurationMs * s.pxPerMs).toInt() + with(density) { 10.dp.roundToPx() }
        Box(
            Modifier
                .trackItem(addX, with(density) { 44.dp.roundToPx() })
                .padding(vertical = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White)
                .clickable { onAddMedia() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add clip", tint = Color.Black)
        }
    }
}

@Composable
private fun VideoClipItem(vm: EditorViewModel, clip: VideoClip, startMs: Long, s: Scale, modifier: Modifier) {
    val selected = vm.selection?.id == clip.id
    val context = LocalContext.current
    val density = LocalDensity.current
    val shape = RoundedCornerShape(6.dp)

    var drag by remember { mutableFloatStateOf(0f) }
    val px by rememberUpdatedState(s.pxPerMs)

    Box(
        modifier
            .zIndex(if (drag != 0f) 1f else 0f)
            // Outside graphicsLayer so drag amounts are not affected by the item's own movement.
            .pointerInput(clip.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { vm.pause(); vm.select(Track.VIDEO, clip.id) },
                    onDragEnd = { vm.moveClip(clip.id, drag / px); drag = 0f },
                    onDragCancel = { drag = 0f }
                ) { change, amount -> change.consume(); drag += amount.x }
            }
            .graphicsLayer { translationX = drag }
            .clip(shape)
            .background(EditorColors.TrackVideo)
            .clickable { vm.select(Track.VIDEO, clip.id) }
            .then(if (selected) Modifier.border(2.dp, Color.White, shape) else Modifier)
    ) {
        val tileMs = TILE_DP / s.dpPerMs
        val tilePx = TILE_DP * density.density
        val first = max(0, floor((s.winStart - startMs) / tileMs).toInt())
        val last = min(ceil(clip.durationMs / tileMs).toInt() - 1, floor((s.winEnd - startMs) / tileMs).toInt())
        for (t in first..last) {
            val centerMs = (t * tileMs + tileMs / 2f)
            val srcMs = ((clip.trimStartMs + (centerMs * clip.speed).toLong()) / 100L) * 100L
            val request = remember(clip.uri, srcMs) {
                ImageRequest.Builder(context).data(clip.uri).apply {
                    if (!clip.isImage) videoFrameMillis(srcMs)
                }.build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .offset { IntOffset((t * tilePx).toInt(), 0) }
                    .width(TILE_DP.dp)
                    .fillMaxHeight()
            )
        }
        if (clip.speed != 1f) {
            Text(
                "${clip.speed}x",
                color = Color.White,
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp)
            )
        }
        KeyMarkers(clip.keyframes, clip.durationMs, s.pxPerMs)
        if (selected) {
            EdgeHandle(Modifier.align(Alignment.CenterStart), left = true) { dx ->
                vm.trimVideoEdge(clip.id, true, dx / s.pxPerMs)
            }
            EdgeHandle(Modifier.align(Alignment.CenterEnd), left = false) { dx ->
                vm.trimVideoEdge(clip.id, false, dx / s.pxPerMs)
            }
        }
    }
}

@Composable
private fun EdgeHandle(modifier: Modifier, left: Boolean, onDrag: (Float) -> Unit) {
    val cb by rememberUpdatedState(onDrag)
    val shape = if (left) RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp)
    else RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp)
    Box(
        modifier
            .width(16.dp)
            .fillMaxHeight()
            .background(Color.White, shape)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    cb(dx)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.width(2.dp).height(16.dp).background(Color(0x88000000)))
    }
}

// ---------------------------------------------------------------------------------------------
//  Audio track
// ---------------------------------------------------------------------------------------------

@Composable
private fun AudioTrack(vm: EditorViewModel, s: Scale, scrollPx: () -> Float, onAddAudio: () -> Unit) {
    val clips = vm.project.audioClips
    val density = LocalDensity.current
    TrackLayout(Modifier.fillMaxWidth().height(AUDIO_H), scrollPx) {
        if (clips.isEmpty()) {
            Box(
                Modifier
                    .trackItem(0, with(density) { 220.dp.roundToPx() })
                    .padding(end = 8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(EditorColors.Surface)
                    .clickable { onAddAudio() },
                contentAlignment = Alignment.CenterStart
            ) {
                Text("+  Add audio", color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp))
            }
        }
        clips.forEach { c ->
            key(c.id) {
                AudioClipItem(
                    vm, c, s,
                    Modifier.trackItem((c.startMs * s.pxPerMs).toInt(), max(4, (c.durationMs * s.pxPerMs).toInt()))
                )
            }
        }
    }
}

@Composable
private fun AudioClipItem(vm: EditorViewModel, clip: AudioClip, s: Scale, modifier: Modifier) {
    val selected = vm.selection?.id == clip.id
    val shape = RoundedCornerShape(6.dp)
    val peaks = vm.waveforms[clip.uri]
    val pxState = rememberUpdatedState(s.pxPerMs)

    Box(
        modifier
            .clip(shape)
            .background(EditorColors.TrackAudio)
            .clickable { vm.select(Track.AUDIO, clip.id) }
            .then(if (selected) Modifier.border(2.dp, Color.White, shape) else Modifier)
            .pointerInput(selected) {
                if (selected) detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    vm.moveItem(Track.AUDIO, clip.id, dx / pxState.value)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (peaks == null || peaks.isEmpty()) {
                drawLine(Color(0x66FFFFFF), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2f)
                return@Canvas
            }
            val bar = 3.dp.toPx()
            val fromX = max(0f, (s.winStart - clip.startMs) * s.pxPerMs)
            val toX = min(size.width, (s.winEnd - clip.startMs) * s.pxPerMs)
            var x = floor(fromX / bar) * bar
            while (x < toX) {
                val tMs = clip.trimStartMs + x / s.pxPerMs
                val idx = (tMs / 1000f * WaveformExtractor.PEAKS_PER_SECOND).toInt()
                val v = if (idx in peaks.indices) peaks[idx] else 0f
                val h = max(2.dp.toPx(), v * size.height * 0.85f)
                drawRect(
                    Color(0xCC25F4EE),
                    topLeft = Offset(x, (size.height - h) / 2f),
                    size = Size(bar * 0.6f, h)
                )
                x += bar
            }
        }
        Text(
            clip.name, color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 1.dp)
        )
        if (selected) {
            EdgeHandle(Modifier.align(Alignment.CenterStart), left = true) { dx ->
                vm.trimItemEdge(Track.AUDIO, clip.id, true, dx / s.pxPerMs)
            }
            EdgeHandle(Modifier.align(Alignment.CenterEnd), left = false) { dx ->
                vm.trimItemEdge(Track.AUDIO, clip.id, false, dx / s.pxPerMs)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
//  Text / sticker / overlay track
// ---------------------------------------------------------------------------------------------

private fun assignLanes(list: List<OverlayClip>): Map<String, Int> {
    val ends = mutableListOf<Long>()
    val out = HashMap<String, Int>()
    list.sortedBy { it.startMs }.forEach { o ->
        var lane = ends.indexOfFirst { it <= o.startMs }
        if (lane < 0) {
            ends += o.endMs
            lane = ends.lastIndex
        } else {
            ends[lane] = o.endMs
        }
        out[o.id] = lane
    }
    return out
}

@Composable
private fun OverlayTrack(vm: EditorViewModel, s: Scale, scrollPx: () -> Float) {
    val overlays = vm.project.overlays
    val lanes = remember(overlays) { assignLanes(overlays) }
    val laneCount = max(1, (lanes.values.maxOrNull() ?: -1) + 1)
    val density = LocalDensity.current
    val laneHpx = with(density) { LANE_H.roundToPx() }
    val gapPx = with(density) { 2.dp.roundToPx() }

    TrackLayout(
        Modifier.fillMaxWidth().height(LANE_H * laneCount + 2.dp * (laneCount - 1)),
        scrollPx
    ) {
        if (overlays.isEmpty()) {
            Box(
                Modifier
                    .trackItem(0, with(density) { 260.dp.roundToPx() }, 0, laneHpx)
                    .padding(end = 8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(EditorColors.Surface),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    "Text, stickers and overlays appear here",
                    color = EditorColors.TextSecondary, fontSize = 11.sp,
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
        }
        overlays.forEach { o ->
            key(o.id) {
                OverlayItem(
                    vm, o, s,
                    Modifier.trackItem(
                        (o.startMs * s.pxPerMs).toInt(),
                        max(8, (o.durationMs * s.pxPerMs).toInt()),
                        (lanes[o.id] ?: 0) * (laneHpx + gapPx),
                        laneHpx
                    )
                )
            }
        }
    }
}

/** Diamonds on a clip bar, one per keyframe inside the clip. */
@Composable
private fun BoxScope.KeyMarkers(keys: List<OverlayKeyframe>, durationMs: Long, pxPerMs: Float) {
    val half = with(LocalDensity.current) { 4.dp.toPx() }
    keys.filter { it.timeMs in 0L..durationMs }.forEach { k ->
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((k.timeMs * pxPerMs - half).toInt(), 0) }
                .size(8.dp)
                .rotate(45f)
                .background(Color.White)
                .border(1.dp, Color.Black)
        )
    }
}

@Composable
private fun OverlayItem(vm: EditorViewModel, o: OverlayClip, s: Scale, modifier: Modifier) {
    val selected = vm.selection?.id == o.id
    val shape = RoundedCornerShape(6.dp)
    val pxState = rememberUpdatedState(s.pxPerMs)
    val color = when (o.kind) {
        OverlayKind.TEXT -> EditorColors.TrackText
        OverlayKind.STICKER -> EditorColors.TrackSticker
        OverlayKind.MEDIA -> EditorColors.TrackMedia
    }
    Box(
        modifier
            .clip(shape)
            .background(color)
            .clickable { vm.select(Track.OVERLAY, o.id) }
            .then(if (selected) Modifier.border(2.dp, Color.White, shape) else Modifier)
            .pointerInput(selected) {
                if (selected) detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    vm.moveItem(Track.OVERLAY, o.id, dx / pxState.value)
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val prefix = when (o.kind) {
            OverlayKind.TEXT -> "T  "
            OverlayKind.STICKER -> ""
            OverlayKind.MEDIA -> "▣  "
        }
        Text(
            prefix + o.label.replace("\n", " "),
            color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = if (selected) 20.dp else 8.dp, end = 20.dp)
        )
        KeyMarkers(o.keyframes, o.durationMs, s.pxPerMs)
        if (selected) {
            EdgeHandle(Modifier.align(Alignment.CenterStart), left = true) { dx ->
                vm.trimItemEdge(Track.OVERLAY, o.id, true, dx / s.pxPerMs)
            }
            EdgeHandle(Modifier.align(Alignment.CenterEnd), left = false) { dx ->
                vm.trimItemEdge(Track.OVERLAY, o.id, false, dx / s.pxPerMs)
            }
        }
    }
}

