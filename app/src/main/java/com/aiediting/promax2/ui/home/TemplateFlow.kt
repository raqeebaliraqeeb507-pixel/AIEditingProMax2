package com.aiediting.promax2.ui.home

import android.content.Intent
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.ProjectRepository
import com.aiediting.promax2.data.creator.PickedMedia
import com.aiediting.promax2.data.creator.ServiceLocator
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.creator.TemplateAssets
import com.aiediting.promax2.data.creator.instantiate
import com.aiediting.promax2.export.ExportEngine
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.MediaProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val downloadLock = Mutex()

/** Downloads an https template clip into cacheDir once and returns its file:// uri. */
private suspend fun cachedClip(cacheDir: File, url: String): String = downloadLock.withLock {
    withContext(Dispatchers.IO) {
        val ext = Uri.parse(url).lastPathSegment.orEmpty().substringAfterLast('.', "").ifEmpty { "mp4" }
        val file = File(cacheDir, "template_clips/${UUID.nameUUIDFromBytes(url.toByteArray())}.$ext")
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            try {
                check(conn.responseCode in 200..299) { "Download failed (${conn.responseCode})" }
                conn.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                        }
                    }
                }
                check(part.renameTo(file)) { "Couldn't save template clip" }
            } finally {
                conn.disconnect()
                part.delete()
            }
        }
        Uri.fromFile(file).toString()
    }
}

private enum class Stage { SELECTED, RENDERING, PREVIEW, EXPORTING, SAVED, FAILED }

/**
 * CapCut-style "Use template" flow:
 * picked media -> Next -> "Loading effects" (real FFmpeg render with the template's speed curve,
 * filter, cut motion and music) -> preview with Play/Pause -> Edit more / Export 720p or 1080p.
 */
@Composable
fun TemplateFlowDialog(
    template: Template,
    uris: List<Uri>,
    onClose: () -> Unit,
    onEditMore: (projectId: String) -> Unit
) {
    val activityContext = LocalContext.current
    val context = remember { activityContext.applicationContext }
    val scope = rememberCoroutineScope()
    val exporter = remember { ExportEngine(context) }
    val repo = remember { ProjectRepository(context) }

    var stage by remember { mutableStateOf(Stage.SELECTED) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf<Project?>(null) }
    var previewFile by remember { mutableStateOf<File?>(null) }
    var res by remember { mutableStateOf(ExportResolution.P1080) }
    var savedUri by remember { mutableStateOf<Uri?>(null) }
    var playing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val working = remember { booleanArrayOf(false) }

    val player = remember {
        ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ALL }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
            if (working[0]) runCatching { exporter.cancel() }
        }
    }
    LaunchedEffect(previewFile) {
        previewFile?.let {
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(it)))
            player.prepare()
            player.playWhenReady = true
        }
    }

    // Prefetch while the user is still on the first screen; startRender() reuses the cache.
    LaunchedEffect(template.id) {
        try {
            val dummy = PickedMedia(uris.first().toString(), "", false, 10_000L)
            template.instantiate(List(template.replaceableCount) { dummy }).videoClips
                .filter { it.uri.startsWith("https://") }
                .forEach { cachedClip(context.cacheDir, it.uri) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // startRender() retries and reports the error.
        }
    }

    fun fail(e: Throwable) {
        errorMsg = e.message ?: "Something went wrong"
        stage = Stage.FAILED
    }

    fun startRender() {
        stage = Stage.RENDERING
        progress = 0f
        status = "Preparing your media…"
        working[0] = true
        job = scope.launch {
            try {
                val picked = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        MediaProbe.takePersistableRead(context, uri)
                        val info = MediaProbe.probe(context, uri)
                        if (!info.isImage && info.durationMs <= 0) null
                        else PickedMedia(uri.toString(), info.name, info.isImage, info.durationMs)
                    }
                }
                if (picked.isEmpty()) throw IllegalStateException("Couldn't read the selected files")
                val needed = template.replaceableCount
                val base = template.instantiate(List(needed) { picked[it % picked.size] })

                val withMusic = TemplateAssets.addMusic(context, template, base) { status = it }
                note = withMusic.note
                val built = withMusic.project.copy(videoClips = withMusic.project.videoClips.map {
                    if (it.uri.startsWith("https://")) it.copy(uri = cachedClip(context.cacheDir, it.uri)) else it
                })
                withContext(Dispatchers.IO) { repo.upsert(built) }
                project = built

                status = "Loading effects…"
                val out = File(context.cacheDir, "template_preview/${built.id}.mp4")
                val result = exporter.export(built.copy(resolution = ExportResolution.P720), out) { progress = it }
                result.fold(
                    onSuccess = {
                        previewFile = out
                        runCatching { ServiceLocator.templates.recordUse(template.id) }
                        stage = Stage.PREVIEW
                    },
                    onFailure = { e -> if (e is CancellationException) throw e else fail(e) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(e)
            } finally {
                working[0] = false
            }
        }
    }

    fun startExport() {
        val p = project ?: return
        val f = previewFile ?: return
        player.pause()
        stage = Stage.EXPORTING
        progress = 0f
        status = "Saving ${res.label} to your gallery…"
        working[0] = true
        job = scope.launch {
            try {
                savedUri = if (res == ExportResolution.P720) {
                    withContext(Dispatchers.IO) { exporter.publish(f) }
                } else {
                    exporter.export(p.copy(resolution = res)) { progress = it }.getOrThrow()
                }
                stage = Stage.SAVED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(e)
            } finally {
                working[0] = false
            }
        }
    }

    fun close() {
        job?.cancel()
        if (working[0]) runCatching { exporter.cancel() }
        onClose()
    }

    Dialog(
        onDismissRequest = { if (stage != Stage.RENDERING && stage != Stage.EXPORTING) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(EditorColors.Background).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        template.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f), maxLines = 1
                    )
                    IconButton(onClick = { close() }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                }
                Spacer(Modifier.height(8.dp))

                when (stage) {
                    Stage.SELECTED -> SelectedStep(template, uris, onNext = { startRender() })
                    Stage.RENDERING, Stage.EXPORTING -> Column(
                        Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = EditorColors.Cyan)
                        Spacer(Modifier.height(20.dp))
                        Text(status, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { progress }, color = EditorColors.Cyan,
                            trackColor = EditorColors.SurfaceHighest, modifier = Modifier.fillMaxWidth(0.7f)
                        )
                        Text(
                            "${(progress * 100).toInt()}%  Keep the app open.",
                            color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    Stage.PREVIEW -> PreviewStep(
                        template = template, player = player, playing = playing, note = note,
                        res = res, onRes = { res = it },
                        onToggle = { if (player.isPlaying) player.pause() else player.play() },
                        onEdit = { project?.let { p -> player.pause(); onEditMore(p.id) } },
                        onExport = { startExport() }
                    )
                    Stage.SAVED -> Column(
                        Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Saved to your gallery", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Movies/AIEditingProMax2 · ${res.label} · no watermark",
                            color = EditorColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = {
                                val u = savedUri ?: return@OutlinedButton
                                runCatching {
                                    activityContext.startActivity(
                                        Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4")
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }
                            }) { Text("Open", color = EditorColors.Cyan) }
                            Button(
                                onClick = { close() },
                                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                            ) { Text("Done", fontWeight = FontWeight.Bold) }
                        }
                    }
                    Stage.FAILED -> Column(
                        Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Couldn't finish", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            errorMsg.orEmpty().take(600), color = EditorColors.TextSecondary, fontSize = 12.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { close() }) { Text("Close", color = Color.White) }
                            Button(
                                onClick = { if (previewFile != null) stage = Stage.PREVIEW else startRender() },
                                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                            ) { Text("Try again", fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }
    }
}

private fun effectsSummary(t: Template): List<String> = buildList {
    if (t.speedCurve) add("Slow-motion speed curve")
    when (t.motion) {
        1 -> add("Zoom punch at every cut")
        2 -> add("Shake at every cut")
    }
    if (t.filter != FilterPreset.NONE) add("${t.filter.label} colour filter")
    add("${t.bpm} BPM background music")
    if (t.overlays.isNotEmpty()) add("Title text")
}

@Composable
private fun SelectedStep(t: Template, uris: List<Uri>, onNext: () -> Unit) {
    val needed = t.replaceableCount
    Column(Modifier.fillMaxSize()) {
        Text("Your media: ${uris.size} selected", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(
            if (uris.size < needed) "This template has $needed slots; your clips will repeat to fill them."
            else "This template uses the first $needed.",
            color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)
        )
        Text("Effects that will be applied", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        effectsSummary(t).forEach {
            Text("•  $it", color = EditorColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onNext, modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black),
            shape = RoundedCornerShape(14.dp)
        ) { Text("Next", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

@Composable
private fun PreviewStep(
    template: Template,
    player: ExoPlayer,
    playing: Boolean,
    note: String?,
    res: ExportResolution,
    onRes: (ExportResolution) -> Unit,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onExport: () -> Unit
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center
        ) {
            val ratio = if (template.aspect == AspectRatio.PORTRAIT) 9f / 16f else 16f / 9f
            Box(Modifier.aspectRatio(ratio).clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                    onRelease = { tv -> player.clearVideoTextureView(tv) },
                    modifier = Modifier.fillMaxSize()
                )
                IconButton(
                    onClick = onToggle,
                    modifier = Modifier.align(Alignment.Center).size(64.dp)
                        .background(Color(0x66000000), RoundedCornerShape(32.dp))
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(36.dp)
                    )
                }
            }
        }
        if (note != null) {
            Text(note, color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ExportResolution.P720, ExportResolution.P1080).forEach { r ->
                FilterChip(
                    selected = res == r, onClick = { onRes(r) }, label = { Text(r.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
                        selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
                    )
                )
            }
            Text("No watermark", color = EditorColors.TextSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Filled.Edit, null, tint = EditorColors.Cyan)
                Spacer(Modifier.width(6.dp))
                Text("Edit more", color = EditorColors.Cyan)
            }
            Button(
                onClick = onExport, modifier = Modifier.weight(1f).height(50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Filled.Download, null)
                Spacer(Modifier.width(6.dp))
                Text("Export", fontWeight = FontWeight.Bold)
            }
        }
    }
}
