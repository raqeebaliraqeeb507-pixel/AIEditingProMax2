package com.aiediting.promax2.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.common.CreatorAvatar
import com.aiediting.promax2.ui.common.formatCount
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.ColorLook
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix

private val SCENES = listOf(
    Color(0xFF4FC3F7) to Color(0xFFFFE082),
    Color(0xFFBA68C8) to Color(0xFFFFAB91),
    Color(0xFF81C784) to Color(0xFFFFF59D),
    Color(0xFFF06292) to Color(0xFF90CAF9),
    Color(0xFF4DB6AC) to Color(0xFFFFCC80),
    Color(0xFF7986CB) to Color(0xFFE6EE9C)
)

/** Full-screen, CapCut-style template preview: live animated demo + "Use Template". */
@Composable
fun TemplatePreviewDialog(t: Template, onClose: () -> Unit, onUse: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.align(Alignment.Center).aspectRatio(t.aspect.ratio)) {
                DemoStage(t)
            }
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(300.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
            )
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(50))
                    ) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    t.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CreatorAvatar(t.creatorName, t.creatorAvatarUri, 30.dp)
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(t.creatorName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "@${t.creatorUsername} · ${formatCount(t.uses)} uses",
                            color = Color(0xCCFFFFFF), fontSize = 11.sp
                        )
                    }
                }
                Text(
                    "${t.meta()} · ${t.aspect.label} · pick ${t.replaceableCount} " +
                        if (t.replaceableCount == 1) "photo or video" else "photos or videos",
                    color = Color(0xCCFFFFFF), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)
                )
                Button(
                    onClick = onUse,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp).height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                ) { Text("Use Template", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
        }
    }
}

private fun slotIndexAt(t: Template, ms: Long): Int {
    var acc = 0L
    t.slots.forEachIndexed { i, s ->
        if (ms < acc + s.durationMs) return i
        acc += s.durationMs
    }
    return (t.slots.size - 1).coerceAtLeast(0)
}

private fun Modifier.colorLook(cf: ColorFilter?): Modifier = if (cf == null) this else this.drawWithContent {
    val paint = Paint().apply { colorFilter = cf }
    drawIntoCanvas { c ->
        c.saveLayer(Rect(0f, 0f, size.width, size.height), paint)
        drawContent()
        c.restore()
    }
}

@Composable
private fun DemoStage(t: Template) {
    val loopMs = t.durationMs.coerceIn(3000L, 12000L)
    var clockMs by remember(t.id) { mutableLongStateOf(0L) }
    var sceneMs by remember(t.id) { mutableLongStateOf(0L) }

    LaunchedEffect(t.id) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000L).coerceIn(0L, 100L)
            last = now
            val tl = if (t.durationMs > 0) clockMs % t.durationMs else 0L
            val slot = t.slots.getOrNull(slotIndexAt(t, tl))
            val speed = if (slot == null || slot.isImage) 1f else slot.speed
            clockMs = (clockMs + dt) % loopMs
            sceneMs += (dt * speed).toLong()
        }
    }

    val tl = if (t.durationMs > 0) clockMs % t.durationMs else 0L
    val idx = slotIndexAt(t, tl)
    val slot = t.slots.getOrNull(idx)
    val slowMo = slot != null && !slot.isImage && slot.speed < 1f

    // Beat zoom: punch in on every beat marker (slot cuts when the template has no markers).
    val beats = remember(t.id) {
        if (t.beatMarkersMs.isNotEmpty()) t.beatMarkersMs
        else {
            var acc = 0L
            t.slots.map { s -> acc.also { acc += s.durationMs } }
        }
    }
    val lastBeat = beats.lastOrNull { it <= tl } ?: 0L
    val beatPunch = exp(-(tl - lastBeat).coerceAtLeast(0L) / 160f)
    val zoom = 1f + 0.10f * beatPunch
    val slowPulse = 0.5f + 0.5f * sin(clockMs / 350f)

    val cf = remember(t.filter, t.adjustments) {
        ColorLook.previewMatrix(t.filter, t.adjustments)?.let { ColorFilter.colorMatrix(ComposeColorMatrix(it.array)) }
    }
    val (skyTop, skyBottom) = SCENES[idx % SCENES.size]

    BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(0.dp))) {
        val stageH = maxHeight.value

        // ---- Scene (with the template's real ColorLook applied) ----
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { scaleX = zoom; scaleY = zoom }
                .colorLook(cf)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRect(Brush.verticalGradient(listOf(skyTop, skyBottom)))
                val p = (sceneMs % 4000L) / 4000f
                drawCircle(
                    Color(0xFFFFF9C4), radius = w * 0.12f,
                    center = Offset(w * (0.15f + 0.7f * p), h * (0.30f - 0.10f * sin(p * Math.PI.toFloat())))
                )
                val mountains = Path().apply {
                    moveTo(0f, h); lineTo(0f, h * 0.72f); lineTo(w * 0.3f, h * 0.5f); lineTo(w * 0.55f, h * 0.74f)
                    lineTo(w * 0.8f, h * 0.55f); lineTo(w, h * 0.75f); lineTo(w, h); close()
                }
                drawPath(mountains, Color(0xFF263238).copy(alpha = 0.85f))
                val bounce = abs(sin(sceneMs / 450f))
                drawCircle(Color.Black.copy(alpha = 0.25f), w * 0.07f, Offset(w * 0.5f, h * 0.80f))
                drawCircle(Color.White, w * 0.09f, Offset(w * 0.5f, h * 0.66f - bounce * h * 0.18f))
                if (t.effect == EffectPreset.GRAIN) {
                    val rnd = Random((sceneMs / 70L).toInt())
                    repeat(140) {
                        drawCircle(
                            Color.White.copy(alpha = 0.22f), radius = 1.5f,
                            center = Offset(rnd.nextFloat() * w, rnd.nextFloat() * h)
                        )
                    }
                }
            }
        }

        // ---- Effect + slow-mo pulse + beat flash ----
        if (t.effect == EffectPreset.VIGNETTE || slowMo) {
            val a = if (slowMo) 0.35f + 0.35f * slowPulse else 0.55f
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = a)))
                )
            )
        }
        Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.16f * beatPunch)))

        // ---- Template text overlays ----
        t.overlays.filter { it.kind != OverlayKind.MEDIA && tl >= it.startMs && tl < it.endMs }.forEach { o ->
            val fade = ((tl - o.startMs) / 250f).coerceIn(0f, 1f)
            Text(
                o.label,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    color = Color.White.copy(alpha = fade),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = (stageH * if (o.kind == OverlayKind.TEXT) 0.06f else 0.12f).sp,
                    shadow = Shadow(Color.Black, Offset.Zero, 10f)
                ),
                modifier = Modifier.align(BiasAlignment(o.posX * 2f - 1f, o.posY * 2f - 1f)).padding(8.dp)
            )
        }

        // ---- Clip progress ----
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            t.slots.forEachIndexed { i, s ->
                Box(
                    Modifier.weight(s.durationMs.toFloat().coerceAtLeast(1f)).height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = if (i <= idx) 0.95f else 0.3f))
                )
            }
        }

        // ---- Badges: music / filter / effect / slow-mo ----
        Column(
            Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 64.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                repeat(4) { i ->
                    Box(
                        Modifier.width(3.dp)
                            .height((4f + 10f * abs(sin(sceneMs / 130f + i * 1.7f))).dp)
                            .background(EditorColors.Cyan, RoundedCornerShape(1.dp))
                    )
                }
                Text(
                    "  ♪ ${if (beats.size > 1) "${beats.size} beats synced" else "Original sound"}",
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
            }
            if (t.filter != FilterPreset.NONE) Badge("🎨 ${t.filter.label} look")
            if (t.effect != EffectPreset.NONE) Badge("✨ ${t.effect.label}")
            if (slowMo) Badge("🐢 SLOW-MO ${slot?.speed}x", Color(0xCC7C4DFF).copy(alpha = 0.6f + 0.4f * slowPulse))
            if (t.aiEnhance) Badge("AI enhance")
        }
    }
}

@Composable
private fun Badge(text: String, bg: Color = Color(0x99000000)) {
    Text(
        text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp)
    )
}
