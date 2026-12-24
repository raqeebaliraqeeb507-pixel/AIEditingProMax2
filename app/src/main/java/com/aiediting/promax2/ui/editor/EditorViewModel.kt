@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.aiediting.promax2.ui.editor
import com.aiediting.promax2.util.SubjectBlur
import com.aiediting.promax2.util.MotionTracker
import android.graphics.RectF
import android.graphics.Bitmap
import com.aiediting.promax2.data.Cutout
import com.aiediting.promax2.util.AutoCutout
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import com.aiediting.promax2.data.OverlayKeyframe
import com.aiediting.promax2.util.VoiceTools
import com.aiediting.promax2.data.ClipTransition
import com.aiediting.promax2.util.ClipRenderer
import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.aiediting.promax2.ai.CaptionPreset
import com.aiediting.promax2.ai.CaptionService
import com.aiediting.promax2.ai.CaptionStyle
import com.aiediting.promax2.ai.MagicEdit
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.AudioClip
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.OverlayClip
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.ProjectRepository
import com.aiediting.promax2.data.SettingsStore
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.data.SpeedRamp
import com.aiediting.promax2.util.ColorLook
import com.aiediting.promax2.data.TextAnim
import com.aiediting.promax2.data.creator.CloudSync
import com.aiediting.promax2.data.creator.ProjectCodec
import com.aiediting.promax2.util.OnlineLibrary
import com.aiediting.promax2.data.creator.CreatorProfile
import com.aiediting.promax2.data.creator.ServiceLocator
import com.aiediting.promax2.data.creator.buildTemplate
import com.aiediting.promax2.data.newId
import com.aiediting.promax2.export.ExportEngine
import com.aiediting.promax2.util.MediaProbe
import com.aiediting.promax2.util.WaveformExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
enum class Track { VIDEO, AUDIO, OVERLAY }
enum class EnhanceStage { Idle, Scanning, Done }
/** A short on-canvas confirmation ("Split applied") shown with a mini progress bar. */
data class ToolFx(val label: String, val id: Int)
data class Selection(val track: Track, val id: String)
sealed interface ExportUi {
data object Idle : ExportUi
data class Running(val progress: Float) : ExportUi
data class Done(val uri: Uri) : ExportUi
data class Failed(val message: String) : ExportUi
}
val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f)
class EditorViewModel(app: Application, private val projectId: String) : AndroidViewModel(app) {
private val repo = ProjectRepository(app)
private val settings = SettingsStore(app)
private val exporter = ExportEngine(app)
private val captions = CaptionService(app, settings)
private val audio = AudioPreview(app)
// ---- Observable state ----------------------------------------------------------------
var project by mutableStateOf(ProjectCodec.loadExtras(app, repo.get(projectId) ?: Project(id = projectId, name = "Untitled")))
private set
private val cloud = CloudSync.get(app)
var playheadMs by mutableLongStateOf(0L)
private set
var isPlaying by mutableStateOf(false)
private set
var selection by mutableStateOf<Selection?>(null)
private set
var canUndo by mutableStateOf(false)
private set
var canRedo by mutableStateOf(false)
private set
var videoAspect by mutableFloatStateOf(16f / 9f)
private set
var busy by mutableStateOf<String?>(null)
private set
var exportState by mutableStateOf<ExportUi>(ExportUi.Idle)
private set
// ---- AI Enhance + on-canvas tool feedback ---------------------------------------------
var enhanceStage by mutableStateOf(EnhanceStage.Idle)
private set
var enhanceProgress by mutableFloatStateOf(0f)
private set
/** True while the user compares against the un-enhanced original. */
var showBefore by mutableStateOf(false)
private set
var toolFx by mutableStateOf<ToolFx?>(null)
private set
private var fxSeq = 0
private var fxJob: Job? = null
private var enhanceJob: Job? = null
/** The signed-in creator profile (null when none). */
var creator by mutableStateOf<CreatorProfile?>(null)
private set
/** Waveform peaks keyed by audio uri. */
val waveforms = mutableStateMapOf<String, FloatArray>()
/** One-shot messages for snackbars. */
val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
// ---- Player ------------------------------------------------------------------------
private val playerListener = object : Player.Listener {
override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
isPlaying = playWhenReady && player.playbackState != Player.STATE_ENDED
}
override fun onPlaybackStateChanged(playbackState: Int) {
if (playbackState == Player.STATE_ENDED) {
player.playWhenReady = false
isPlaying = false
playheadMs = project.videoDurationMs
}
}
override fun onPlayerError(error: PlaybackException) {
pause()
lastPlaylistSig = null // next play() rebuilds the playlist
say("Playback error (${error.errorCodeName}). Check that the file is still available.")
}
override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
applyCurrentSpeed()
}
override fun onVideoSizeChanged(videoSize: VideoSize) {
if (videoSize.width > 0 && videoSize.height > 0) {
videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
}
}
}
val player: ExoPlayer = ExoPlayer.Builder(app).build().apply { addListener(playerListener) }
// ---- History -----------------------------------------------------------------------
private val undoStack = ArrayDeque<Project>()
private val redoStack = ArrayDeque<Project>()
private var lastKey: String? = null
private var lastKeyAt = 0L
private var lastPlaylistSig: String? = null
private var playlistJob: Job? = null
private var saveJob: Job? = null
private var exportJob: Job? = null
private var scrubAcc = 0f
private var accKey = ""
private var acc = 0f
init {
viewModelScope.launch { ServiceLocator.accounts.profile.collect { creator = it } }
viewModelScope.launch {
    val opened = project
    val newer = cloud.pullDraft(opened) ?: return@launch
    // Never overwrite edits made while the download was running.
    if (project === opened) { change { newer }; say("Cloud draft restored (Undo to revert)") }
}
refreshWaveforms()
syncPlaylist()
viewModelScope.launch {
    kotlinx.coroutines.yield() // run after all properties are initialised
    val prefs = getApplication<Application>().getSharedPreferences("auto_edit", android.content.Context.MODE_PRIVATE)
    val wanted = prefs.getString(projectId, null) ?: return@launch
    prefs.edit().remove(projectId).apply() // apply only once
    if ("clean" in wanted) change { it.copy(aiEnhance = true, aiDenoise = true) }
    if ("slow" in wanted) smoothSlowMo()
}
viewModelScope.launch {
while (isActive) {
delay(if (isPlaying) 33L else 120L)
try {
if (isPlaying) {
val t = playerTimelineMs().coerceIn(0L, project.videoDurationMs)
if (t != playheadMs) playheadMs = t
}
val rec = recording
val vc = currentVideoClip
player.volume = if (rec || vc?.muted == true) 0f else (vc?.volume ?: 1f).coerceIn(0f, 1f)
val duck = project.duckGain(playheadMs)
val tracks = if (duck >= 1f) project.audioClips else project.audioClips.map { if (it.isVoice) it else it.copy(volume = it.volume * duck) }
audio.sync(tracks, playheadMs, isPlaying && !rec)
} catch (e: CancellationException) {
throw e
} catch (e: Exception) {
// A bad frame of bookkeeping must never take the whole app down.
android.util.Log.e("EditorVM", "tick failed", e)
}
}
}
}
// =====================================================================================
//  Derived info
// =====================================================================================
val videoOffsets: List<Long>
get() {
var acc = 0L
return project.videoClips.map { c -> acc.also { acc += c.durationMs } }
}
/** The main-track clip under the playhead. */
val currentVideoClip: VideoClip?
get() = clipAt(playheadMs)?.second
val selectedVideoClip: VideoClip?
get() = selection?.takeIf { it.track == Track.VIDEO }
?.let { s -> project.videoClips.firstOrNull { it.id == s.id } }
val selectedOverlay: OverlayClip?
get() = selection?.takeIf { it.track == Track.OVERLAY }
?.let { s -> project.overlays.firstOrNull { it.id == s.id } }
private fun clipAt(ms: Long): Pair<Int, VideoClip>? {
val clips = project.videoClips
if (clips.isEmpty()) return null
var start = 0L
clips.forEachIndexed { i, c ->
if (ms < start + c.durationMs || i == clips.lastIndex) return i to c
start += c.durationMs
}
return null
}
private fun offsetOf(index: Int): Long = project.videoClips.take(index).sumOf { it.durationMs }
private fun playerTimelineMs(): Long {
val clips = project.videoClips
if (clips.isEmpty() || player.mediaItemCount != clips.size) return playheadMs
val i = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
return offsetOf(i) + (player.currentPosition / clips[i].speed).toLong()
}
// =====================================================================================
//  History core
// =====================================================================================
private fun change(key: String? = null, block: (Project) -> Project) {
val old = project
val updated = block(old)
if (updated == old) return
val now = SystemClock.elapsedRealtime()
val coalesce = key != null && key == lastKey && now - lastKeyAt < 800
if (!coalesce) {
undoStack.addLast(old)
if (undoStack.size > 80) undoStack.removeFirst()
}
lastKey = key
lastKeyAt = now
redoStack.clear()
project = updated.copy(updatedAt = System.currentTimeMillis())
afterProjectChanged()
}
private fun afterProjectChanged() {
canUndo = undoStack.isNotEmpty()
canRedo = redoStack.isNotEmpty()
selection?.let { s ->
val exists = when (s.track) {
Track.VIDEO -> project.videoClips.any { it.id == s.id }
Track.AUDIO -> project.audioClips.any { it.id == s.id }
Track.OVERLAY -> project.overlays.any { it.id == s.id }
}
if (!exists) selection = null
}
if (playheadMs > project.videoDurationMs) playheadMs = project.videoDurationMs
schedulePlaylistSync()
scheduleSave()
refreshWaveforms()
}
fun undo() {
val prev = undoStack.removeLastOrNull() ?: return
redoStack.addLast(project)
project = prev
lastKey = null
afterProjectChanged()
}
fun redo() {
val next = redoStack.removeLastOrNull() ?: return
undoStack.addLast(project)
project = next
lastKey = null
afterProjectChanged()
}
private fun scheduleSave() {
saveJob?.cancel()
saveJob = viewModelScope.launch {
delay(400)
val snapshot = project
runCatching { withContext(Dispatchers.IO) { repo.upsert(snapshot); ProjectCodec.saveExtras(getApplication(), snapshot) } }
cloud.pushDraft(snapshot)
}
}
/** Persist immediately (called when leaving the editor). */
fun saveNow() {
saveJob?.cancel()
repo.upsert(project)
ProjectCodec.saveExtras(getApplication(), project)
cloud.pushDraft(project)
}
private fun say(text: String) {
messages.tryEmit(text)
}
/** Collects sub-millisecond drag deltas so slow drags at high zoom are not lost. */
private fun takeWhole(key: String, delta: Float): Long {
if (key != accKey) {
accKey = key
acc = 0f
}
acc += delta
val whole = acc.toLong()
acc -= whole
return whole
}
// =====================================================================================
//  Playback
// =====================================================================================
private fun schedulePlaylistSync() {
playlistJob?.cancel()
playlistJob = viewModelScope.launch {
delay(120)
syncPlaylist()
}
}
private fun mediaItemOf(c: VideoClip): MediaItem {
val b = MediaItem.Builder().setUri(c.uri)
if (c.isImage) {
b.setImageDurationMs(c.durationMs)
} else {
b.setClippingConfiguration(
MediaItem.ClippingConfiguration.Builder()
.setStartPositionMs(c.trimStartMs)
.setEndPositionMs(c.trimEndMs)
.build()
)
}
return b.build()
}
private fun syncPlaylist() {
val clips = project.videoClips
val sig = clips.joinToString("|") { "${it.id}:${it.uri}:${it.trimStartMs}:${it.trimEndMs}:${it.speed}" }
if (sig == lastPlaylistSig) return
lastPlaylistSig = sig
if (clips.isEmpty()) {
player.clearMediaItems()
return
}
val wasPlaying = isPlaying
val (idx, local) = locate(playheadMs)
player.setMediaItems(clips.map(::mediaItemOf), idx, local)
player.prepare()
player.playWhenReady = wasPlaying
applyCurrentSpeed()
}
/** Timeline ms -> (clip index, position inside the clip's window in source time). */
private fun locate(ms: Long): Pair<Int, Long> {
val (i, c) = clipAt(ms) ?: return 0 to 0L
val local = ((ms - offsetOf(i)).coerceAtLeast(0L) * c.speed).toLong()
return i to local.coerceIn(0L, (c.sourceSpanMs - 1).coerceAtLeast(0L))
}
private fun applyCurrentSpeed() {
val clips = project.videoClips
if (clips.isEmpty() || player.mediaItemCount != clips.size) return
val c = clips[player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)]
player.setPlaybackSpeed(if (c.isImage) 1f else c.speed)
}
fun seekTo(ms: Long) {
playheadMs = ms.coerceIn(0L, project.videoDurationMs)
if (project.videoClips.isEmpty() || player.mediaItemCount != project.videoClips.size) return
val (i, local) = locate(playheadMs)
player.seekTo(i, local)
}
fun scrubBy(deltaMs: Float) {
if (isPlaying) pause()
scrubAcc += deltaMs
val whole = scrubAcc.toLong()
scrubAcc -= whole
if (whole != 0L) seekTo(playheadMs + whole)
}
fun play() {
if (project.videoClips.isEmpty()) return say("Add a video or photo first")
syncPlaylist()
if (playheadMs >= project.videoDurationMs - 30) seekTo(0)
player.playWhenReady = true
isPlaying = true
}
fun pause() {
player.playWhenReady = false
isPlaying = false
}
fun togglePlay() = if (isPlaying) pause() else play()
/** Template flow: restart from 0 and play so the finished edit is visible immediately. */
fun playTemplatePreview() {
if (project.videoClips.isEmpty()) return
pause()
syncPlaylist()
seekTo(0)
play()
}
// =====================================================================================
//  Selection
// =====================================================================================
fun select(track: Track, id: String) {
selection = Selection(track, id)
}
fun clearSelection() {
selection = null
}
// =====================================================================================
//  Import
// =====================================================================================
fun addMedia(uris: List<Uri>, onAdded: () -> Unit = {}) {
if (uris.isEmpty()) return
viewModelScope.launch {
busy = "Importing…"
val clips = withContext(Dispatchers.IO) {
uris.mapNotNull { uri ->
MediaProbe.takePersistableRead(getApplication(), uri)
val info = MediaProbe.probe(getApplication(), uri)
when {
info.isImage -> VideoClip(
uri = uri.toString(), name = info.name, isImage = true,
sourceDurationMs = MediaProbe.MAX_IMAGE_DURATION_MS,
trimStartMs = 0L, trimEndMs = MediaProbe.DEFAULT_IMAGE_DURATION_MS
)
info.durationMs > 0 -> VideoClip(
uri = uri.toString(), name = info.name, isImage = false,
sourceDurationMs = info.durationMs, trimStartMs = 0L, trimEndMs = info.durationMs
)
else -> null
}
}
}
busy = null
if (clips.isEmpty()) {
say("Couldn't read that file")
} else {
change { it.copy(videoClips = it.videoClips + clips) }
onAdded()
}
}
}
fun addAudio(uri: Uri) {
viewModelScope.launch {
busy = "Importing audio…"
val info = withContext(Dispatchers.IO) {
MediaProbe.takePersistableRead(getApplication(), uri)
MediaProbe.probe(getApplication(), uri)
}
busy = null
if (info.durationMs <= 0) return@launch say("Couldn't read that audio file")
val start = playheadMs.coerceAtMost((project.videoDurationMs - 100).coerceAtLeast(0))
val clip = AudioClip(
uri = uri.toString(), name = info.name, startMs = start,
sourceDurationMs = info.durationMs, trimStartMs = 0L, trimEndMs = info.durationMs
)
change { it.copy(audioClips = it.audioClips + clip) }
selection = Selection(Track.AUDIO, clip.id)
}
}
// ---- Audius song search (free public API) ---------------------------------------------
data class Song(val id: String, val title: String, val artist: String, val seconds: Int)
var songs by mutableStateOf<List<Song>>(emptyList())
    private set
var previewingSong by mutableStateOf<String?>(null)
    private set
private var songPlayer: ExoPlayer? = null
private val audius = "https://api.audius.co/v1/tracks"
private fun streamUrl(id: String) = "$audius/$id/stream?app_name=AIEditingProMax2"

private fun <R> open(url: String, read: (java.io.InputStream) -> R): R {
    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = 15_000
    c.readTimeout = 30_000
    return try {
        check(c.responseCode == 200)
        c.inputStream.use(read)
    } finally {
        c.disconnect()
    }
}

fun searchSongs(query: String) {
    if (query.isBlank()) return
    fetch("Searching…", {
        val url = "$audius/search?app_name=AIEditingProMax2&query=" + Uri.encode(query.trim())
        val data = org.json.JSONObject(open(url) { it.bufferedReader().readText() }).getJSONArray("data")
        (0 until data.length()).map { data.getJSONObject(it) }
            .filterNot { it.optBoolean("is_stream_gated") }
            .map { Song(it.getString("id"), it.optString("title"), it.optJSONObject("user")?.optString("name").orEmpty(), it.optInt("duration")) }
    }) {
        songs = it
        if (it.isEmpty()) say("No songs found")
    }
}

fun previewSong(song: Song) {
    if (previewingSong == song.id) return stopSongPreview()
    pause()
    val p = songPlayer ?: ExoPlayer.Builder(getApplication<Application>()).build().also { songPlayer = it }
    p.setMediaItem(MediaItem.fromUri(streamUrl(song.id)))
    p.prepare()
    p.play()
    previewingSong = song.id
}

fun stopSongPreview() {
    songPlayer?.stop()
    previewingSong = null
}

/** Downloads into cacheDir once, then adds it at [startMs] on the timeline. */
fun useSong(song: Song, startMs: Long = playheadMs) {
    stopSongPreview()
    fetch("Loading music…", {
        val dir = File(getApplication<Application>().cacheDir, "audius").apply { mkdirs() }
        val file = File(dir, song.id.filter { it.isLetterOrDigit() } + ".mp3")
        if (file.length() == 0L) {
            val part = File(file.path + ".part")
            open(streamUrl(song.id)) { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(file))
        }
        file
    }) { addSound(it, "${song.title} - ${song.artist}", startMs) }
}

/** Trim [fromMs]..[toMs] of the song and place it at [startMs] on the timeline. */
fun setSongRange(id: String, fromMs: Long, toMs: Long, startMs: Long) = updateAudio(id) {
    val from = fromMs.coerceIn(0L, (it.sourceDurationMs - 100).coerceAtLeast(0L))
    val to = toMs.coerceIn((from + 100).coerceAtMost(it.sourceDurationMs), it.sourceDurationMs)
    it.copy(trimStartMs = from, trimEndMs = to, startMs = startMs.coerceAtLeast(0L))
}

fun addMediaOverlay(uri: Uri) {
if (project.videoClips.isEmpty()) return say("Add a video first")
viewModelScope.launch {
val isImage = withContext(Dispatchers.IO) {
MediaProbe.takePersistableRead(getApplication(), uri)
MediaProbe.probe(getApplication(), uri)
}
val dur = if (isImage.isImage) 3000L else isImage.durationMs.coerceAtMost(5000L)
if (dur <= 0) return@launch say("Couldn't read that file")
val o = newOverlay(OverlayKind.MEDIA, isImage.name, dur, uri.toString(), 0.7f, 0.3f)
change { it.copy(overlays = it.overlays + o) }
selection = Selection(Track.OVERLAY, o.id)
}
}
private fun refreshWaveforms() {
project.audioClips.map { it.uri }.distinct().filter { it !in waveforms }.forEach { uri ->
waveforms[uri] = FloatArray(0) // marks "in progress" so it is only computed once
viewModelScope.launch {
waveforms[uri] = WaveformExtractor.extract(getApplication(), Uri.parse(uri))
}
}
}
// =====================================================================================
//  Edit operations
// =====================================================================================
private companion object {
const val MIN_MS = 250L
const val KEY_SNAP_MS = 100L
}
fun split() = tracked("Split applied") { doSplit() }
private fun doSplit() {
val ph = playheadMs
val sel = selection
when (sel?.track ?: Track.VIDEO) {
Track.VIDEO -> {
val (idx, clip) = clipAt(ph) ?: return say("Add a clip first")
val local = ph - offsetOf(idx)
if (local < MIN_MS || clip.durationMs - local < MIN_MS) {
return say("Move the playhead inside the clip to split it")
}
val cut = clip.trimStartMs + (local * clip.speed).toLong()
val a = clip.copy(trimEndMs = cut)
val b = clip.copy(id = newId(), trimStartMs = cut, transition = ClipTransition.NONE).shiftKeys(local)
change { p ->
p.copy(videoClips = p.videoClips.toMutableList().also {
it[idx] = a
it.add(idx + 1, b)
})
}
selection = Selection(Track.VIDEO, b.id)
}
Track.AUDIO -> {
val c = project.audioClips.firstOrNull { it.id == sel!!.id } ?: return
val local = ph - c.startMs
if (local < MIN_MS || c.durationMs - local < MIN_MS) return say("Move the playhead inside the audio clip")
val a = c.copy(trimEndMs = c.trimStartMs + local, fadeOutMs = 0)
val b = c.copy(id = newId(), startMs = ph, trimStartMs = c.trimStartMs + local, fadeInMs = 0)
change { p -> p.copy(audioClips = p.audioClips.flatMap { if (it.id == c.id) listOf(a, b) else listOf(it) }) }
selection = Selection(Track.AUDIO, b.id)
}
Track.OVERLAY -> {
val o = project.overlays.firstOrNull { it.id == sel!!.id } ?: return
val local = ph - o.startMs
if (local < MIN_MS || o.durationMs - local < MIN_MS) return say("Move the playhead inside the layer")
val a = o.copy(durationMs = local)
val b = o.copy(id = newId(), startMs = ph, durationMs = o.durationMs - local).shiftKeys(local)
change { p -> p.copy(overlays = p.overlays.flatMap { if (it.id == o.id) listOf(a, b) else listOf(it) }) }
selection = Selection(Track.OVERLAY, b.id)
}
}
}
fun delete() = tracked("Deleted") { doDelete() }
private fun doDelete() {
val sel = selection ?: return say("Tap a clip on the timeline to select it")
change { p ->
when (sel.track) {
Track.VIDEO -> p.copy(videoClips = p.videoClips.filter { it.id != sel.id })
Track.AUDIO -> p.copy(audioClips = p.audioClips.filter { it.id != sel.id })
Track.OVERLAY -> p.copy(overlays = p.overlays.filter { it.id != sel.id })
}
}
selection = null
seekTo(playheadMs)
}
fun duplicate() = tracked("Duplicated") { doDuplicate() }
private fun doDuplicate() {
val sel = selection ?: return say("Tap a clip on the timeline to select it")
when (sel.track) {
Track.VIDEO -> {
val idx = project.videoClips.indexOfFirst { it.id == sel.id }
if (idx < 0) return
val copy = project.videoClips[idx].copy(id = newId())
change { p -> p.copy(videoClips = p.videoClips.toMutableList().also { it.add(idx + 1, copy) }) }
selection = Selection(Track.VIDEO, copy.id)
}
Track.AUDIO -> {
val c = project.audioClips.firstOrNull { it.id == sel.id } ?: return
val copy = c.copy(id = newId(), startMs = c.endMs)
change { p -> p.copy(audioClips = p.audioClips + copy) }
selection = Selection(Track.AUDIO, copy.id)
}
Track.OVERLAY -> {
val o = project.overlays.firstOrNull { it.id == sel.id } ?: return
val copy = o.copy(id = newId(), startMs = o.endMs, posY = (o.posY + 0.08f).coerceAtMost(0.95f),
    keyframes = o.keyframes.map { it.copy(posY = (it.posY + 0.08f).coerceAtMost(0.95f)) })
change { p -> p.copy(overlays = p.overlays + copy) }
selection = Selection(Track.OVERLAY, copy.id)
}
}
}
/** Removes everything before (left=true) or after (left=false) the playhead on the clip under it. */
fun trimAtPlayhead(left: Boolean) = tracked("Trimmed") { doTrimAtPlayhead(left) }
private fun doTrimAtPlayhead(left: Boolean) {
val (idx, clip) = clipAt(playheadMs) ?: return say("Add a clip first")
val local = playheadMs - offsetOf(idx)
if (local < MIN_MS || clip.durationMs - local < MIN_MS) return say("Move the playhead inside the clip")
val cut = clip.trimStartMs + (local * clip.speed).toLong()
val updated = if (left) clip.copy(trimStartMs = cut).shiftKeys(local) else clip.copy(trimEndMs = cut)
change { p -> p.copy(videoClips = p.videoClips.map { if (it.id == clip.id) updated else it }) }
selection = Selection(Track.VIDEO, clip.id)
if (left) seekTo(offsetOf(idx)) else seekTo(playheadMs)
}
fun setSpeed(speed: Float) = tracked("Speed ${speed}x") { doSetSpeed(speed) }
private fun doSetSpeed(speed: Float) {
val target = selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first")
if (target.isImage) return say("Speed applies to video clips, not photos")
change { p -> p.copy(videoClips = p.videoClips.map { if (it.id == target.id) it.copy(speed = speed,
    keyframes = it.keyframes.map { k -> k.copy(timeMs = (k.timeMs * it.speed / speed).toLong()) }) else it }) }
selection = Selection(Track.VIDEO, target.id)
}
// ---- Drag handles on the timeline --------------------------------------------------
fun trimVideoEdge(id: String, startSide: Boolean, deltaMs: Float) {
val clip = project.videoClips.firstOrNull { it.id == id } ?: return
val d = takeWhole("tv:$id:$startSide", deltaMs * clip.speed)
if (d == 0L) return
val minSrc = (MIN_MS * clip.speed).toLong()
change("tv:$id:$startSide") { p ->
p.copy(videoClips = p.videoClips.map { c ->
if (c.id != id) c
else if (startSide) {
val nt = (c.trimStartMs + d).clampSafe(0L, c.trimEndMs - minSrc)
c.copy(trimStartMs = nt).shiftKeys(((nt - c.trimStartMs) / c.speed).toLong())
}
else c.copy(trimEndMs = (c.trimEndMs + d).clampSafe(c.trimStartMs + minSrc, c.sourceDurationMs))
})
}
}
fun trimItemEdge(track: Track, id: String, startSide: Boolean, deltaMs: Float) {
val d = takeWhole("ti:$id:$startSide", deltaMs)
if (d == 0L) return
change("ti:$id:$startSide") { p ->
when (track) {
Track.AUDIO -> p.copy(audioClips = p.audioClips.map { c ->
if (c.id != id) c
else if (startSide) {
val nt = (c.trimStartMs + d).clampSafe(0L, c.trimEndMs - MIN_MS)
c.copy(trimStartMs = nt, startMs = (c.startMs + (nt - c.trimStartMs)).coerceAtLeast(0L))
} else c.copy(trimEndMs = (c.trimEndMs + d).clampSafe(c.trimStartMs + MIN_MS, c.sourceDurationMs))
})
Track.OVERLAY -> p.copy(overlays = p.overlays.map { o ->
if (o.id != id) o
else if (startSide) {
val ns = (o.startMs + d).clampSafe(0L, o.endMs - MIN_MS)
o.copy(startMs = ns, durationMs = o.endMs - ns).shiftKeys(ns - o.startMs)
} else o.copy(durationMs = (o.durationMs + d).coerceAtLeast(MIN_MS))
})
Track.VIDEO -> p
}
}
}
fun moveItem(track: Track, id: String, deltaMs: Float) {
val d = takeWhole("mv:$id", deltaMs)
if (d == 0L) return
val maxStart = (project.videoDurationMs - 100).coerceAtLeast(0L)
change("mv:$id") { p ->
when (track) {
Track.AUDIO -> p.copy(audioClips = p.audioClips.map {
if (it.id == id) it.copy(startMs = (it.startMs + d).coerceIn(0L, maxStart)) else it
})
Track.OVERLAY -> p.copy(overlays = p.overlays.map {
if (it.id == id) it.copy(startMs = (it.startMs + d).coerceIn(0L, maxStart)) else it
})
Track.VIDEO -> p
}
}
}
// =====================================================================================
//  Text / stickers / overlay position
// =====================================================================================
private fun newOverlay(
kind: OverlayKind, label: String, desiredMs: Long,
uri: String? = null, x: Float = 0.5f, y: Float = 0.5f
): OverlayClip {
val total = project.videoDurationMs
val start = playheadMs.coerceAtMost((total - MIN_MS * 2).coerceAtLeast(0L))
val dur = desiredMs.coerceAtMost((total - start).coerceAtLeast(MIN_MS))
return OverlayClip(kind = kind, label = label, uri = uri, startMs = start, durationMs = dur, posX = x, posY = y)
}
fun addText(text: String) = tracked("Text added") { doAddText(text) }
private fun doAddText(text: String) {
if (text.isBlank()) return
if (project.videoClips.isEmpty()) return say("Add a video first")
val o = newOverlay(OverlayKind.TEXT, text.trim(), 3000L)
change { it.copy(overlays = it.overlays + o) }
selection = Selection(Track.OVERLAY, o.id)
}
fun editText(id: String, text: String) {
if (text.isBlank()) return
change { p -> p.copy(overlays = p.overlays.map { if (it.id == id) it.copy(label = text.trim()) else it }) }
}
fun addSticker(emoji: String) = tracked("Sticker added") { doAddSticker(emoji) }
private fun doAddSticker(emoji: String) {
if (project.videoClips.isEmpty()) return say("Add a video first")
val o = newOverlay(OverlayKind.STICKER, emoji, 3000L)
change { it.copy(overlays = it.overlays + o) }
selection = Selection(Track.OVERLAY, o.id)
}
fun moveOverlay(id: String, dxFrac: Float, dyFrac: Float) = transformOverlay(id, dxFrac, dyFrac, 1f, 0f)

private fun List<OverlayKeyframe>.upsert(k: OverlayKeyframe) =
    (filter { abs(it.timeMs - k.timeMs) > KEY_SNAP_MS } + k).sortedBy { it.timeMs }

/** The layer or clip the transform tools act on, with the playhead in its local time. */
private class Target(val id: String, val overlay: Boolean, val localMs: Long, val keys: List<OverlayKeyframe>, val pose: OverlayKeyframe)

private fun overlayTarget(id: String): Target? {
    val o = project.overlays.firstOrNull { it.id == id } ?: return null
    val t = playheadMs - o.startMs
    return if (t in 0L..o.durationMs) Target(o.id, true, t, o.keyframes, o.poseAt(t)) else null
}

private fun target(): Target? {
    val sel = selection
    if (sel?.track == Track.AUDIO) return null
    if (sel?.track == Track.OVERLAY) return overlayTarget(sel.id)
    val c = selectedVideoClip ?: currentVideoClip ?: return null
    val t = playheadMs - offsetOf(project.videoClips.indexOfFirst { it.id == c.id }.coerceAtLeast(0))
    return if (t in 0L..c.durationMs) Target(c.id, false, t, c.keyframes, c.poseAt(t)) else null
}

/** Stores [next]: as a keyframe on an animated item, otherwise as its fixed pose. */
private fun writePose(t: Target, next: OverlayKeyframe, keys: List<OverlayKeyframe>, key: String? = null) {
    val fixed = keys.isEmpty()
    change(key) { p ->
        if (t.overlay) p.copy(overlays = p.overlays.map { o ->
            if (o.id != t.id) o
            else if (fixed) o.copy(keyframes = keys, posX = next.posX, posY = next.posY, scale = next.scale,
                rotationDeg = next.rotationDeg, opacity = next.opacity)
            else o.copy(keyframes = keys)
        }) else p.copy(videoClips = p.videoClips.map { c ->
            if (c.id != t.id) c
            else if (fixed) c.copy(keyframes = keys, posX = next.posX, posY = next.posY, scale = next.scale,
                angleDeg = next.rotationDeg, opacity = next.opacity)
            else c.copy(keyframes = keys)
        })
    }
}

private fun edit(t: Target, key: String, f: (OverlayKeyframe) -> OverlayKeyframe) {
    val next = f(t.pose)
    writePose(t, next, if (t.keys.isEmpty()) t.keys else t.keys.upsert(next), key)
}

private fun move(t: Target, dx: Float, dy: Float, zoom: Float, turn: Float) = edit(t, "tf:${t.id}") {
    it.copy(
        posX = (it.posX + dx).coerceIn(0.03f, 0.97f), posY = (it.posY + dy).coerceIn(0.03f, 0.97f),
        scale = (it.scale * zoom).coerceIn(0.2f, 3f), rotationDeg = it.rotationDeg + turn
    )
}

/** Drag, pinch and twist. On an animated item this writes a keyframe at the playhead. */
fun transformOverlay(id: String, dx: Float, dy: Float, zoom: Float, turn: Float) {
    move(overlayTarget(id) ?: return, dx, dy, zoom, turn)
}

/** Canvas gesture on whatever is selected (layer or video clip). */
fun transformSelected(dx: Float, dy: Float, zoom: Float, turn: Float) {
    if (selection == null) return
    move(target() ?: return, dx, dy, zoom, turn)
}

val canKeyframe: Boolean get() = target() != null

/** Opacity of the selected item at the playhead, or null when there is nothing to adjust. */
val selectedOpacity: Float? get() = if (selection == null) null else target()?.pose?.opacity

fun setOpacity(value: Float) {
    val t = target() ?: return
    edit(t, "op:${t.id}") { it.copy(opacity = value.coerceIn(0f, 1f)) }
}

val hasKeyframeAtPlayhead: Boolean
    get() = target()?.let { t -> t.keys.any { abs(it.timeMs - t.localMs) <= KEY_SNAP_MS } } == true

fun toggleKeyframe() {
    pause()
    val t = target() ?: return say("Move the playhead inside the selected clip")
    val had = hasKeyframeAtPlayhead
    val keys = if (had) t.keys.filter { abs(it.timeMs - t.localMs) > KEY_SNAP_MS } else t.keys.upsert(t.pose)
    selection = Selection(if (t.overlay) Track.OVERLAY else Track.VIDEO, t.id)
    writePose(t, t.pose, keys)
    announce(if (had) "Keyframe removed" else "Keyframe added")
}

// ---- Sound -------------------------------------------------------------------------

fun updateAudio(id: String, f: (AudioClip) -> AudioClip) =
    change("snd:$id") { p -> p.copy(audioClips = p.audioClips.map { if (it.id == id) f(it) else it }) }

fun updateVideoSound(id: String, f: (VideoClip) -> VideoClip) =
    change("snd:$id") { p -> p.copy(videoClips = p.videoClips.map { if (it.id == id) f(it) else it }) }

val selectedAudioClip: AudioClip?
    get() = selection?.takeIf { it.track == Track.AUDIO }
        ?.let { s -> project.audioClips.firstOrNull { it.id == s.id } }

var recording by mutableStateOf(false)
    private set
private var recorder: MediaRecorder? = null
private var recordFile: File? = null
private var recordStart = 0L

fun startVoiceover() {
    if (recording) return
    if (project.videoClips.isEmpty()) return say("Add a video first")
    pause()
    if (playheadMs >= project.videoDurationMs - 100) seekTo(0)
    val app = getApplication<Application>()
    val file = File(File(app.filesDir, "derived").apply { mkdirs() }, "vo_${System.currentTimeMillis()}.m4a")
    @Suppress("DEPRECATION")
    val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()
    val ok = runCatching {
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioSamplingRate(44100)
        r.setAudioEncodingBitRate(128_000)
        r.setOutputFile(file.absolutePath)
        r.prepare()
        r.start()
    }.isSuccess
    if (!ok) {
        r.release()
        return say("Couldn't start the microphone")
    }
    recorder = r
    recordFile = file
    recordStart = playheadMs
    recording = true
    play()
}

fun stopVoiceover() {
    val r = recorder ?: return
    val file = recordFile ?: return
    val ok = runCatching { r.stop() }.isSuccess
    r.release()
    recorder = null
    recording = false
    pause()
    if (ok) addSound(file, "Voiceover", recordStart) else say("Recording was too short")
}

private fun addSound(file: File, name: String, startMs: Long) {
    val uri = Uri.fromFile(file)
    val dur = MediaProbe.probe(getApplication<Application>(), uri).durationMs
    if (dur <= 0) return say("Couldn't read the new audio")
    val clip = AudioClip(uri = uri.toString(), name = name, startMs = startMs,
        sourceDurationMs = dur, trimStartMs = 0L, trimEndMs = dur)
    change { it.copy(audioClips = it.audioClips + clip) }
    selection = Selection(Track.AUDIO, clip.id)
    announce("$name added")
}

fun textToSpeech() {
    val o = selectedOverlay?.takeIf { it.kind == OverlayKind.TEXT } ?: return say("Select a text layer first")
    if (busy != null) return
    viewModelScope.launch {
        busy = "Creating speech…"
        val file = runCatching { VoiceTools.speak(getApplication<Application>(), o.label, o.font == 1) }.getOrNull()
        busy = null
        if (file == null) say("This phone has no text-to-speech voice for that text")
        else addSound(file, "Speech", o.startMs)
    }
}

// =====================================================================================
//  Look / project settings
// =====================================================================================
fun announce(label: String) {
fxJob?.cancel()
val id = ++fxSeq
toolFx = ToolFx(label, id)
fxJob = viewModelScope.launch {
delay(1600)
if (toolFx?.id == id) toolFx = null
}
}
private fun editClip(label: String, f: (VideoClip) -> VideoClip) {
    val t = selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first")
    change { p -> p.copy(videoClips = p.videoClips.map { if (it.id == t.id) f(it) else it }) }
    selection = Selection(Track.VIDEO, t.id)
    announce(label)
}

fun rotateClip() = editClip("Rotated") { it.copy(rotationDeg = (it.rotationDeg + 90) % 360) }
fun mirrorClip() = editClip("Mirrored") { it.copy(mirrorH = !it.mirrorH) }

fun setTransition(t: ClipTransition) {
    editClip("Transition: ${t.label}") { it.copy(transition = t) }
    val i = project.videoClips.indexOfFirst { it.id == selection?.id }
    if (i >= 0 && t != ClipTransition.NONE) { seekTo(offsetOf(i)); play() }
}

fun reverseClip() {
    val t = selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first")
    if (t.isImage) return say("Reverse needs a video clip")
    if (t.sourceSpanMs > 60_000) return say("Trim to 60 s or less first")
    if (busy != null) return
    pause()
    viewModelScope.launch {
        busy = "Reversing…"
        val r = runCatching {
            withContext(Dispatchers.IO) {
                val f = ClipRenderer.reverse(getApplication<Application>(), t)
                val uri = Uri.fromFile(f)
                f to MediaProbe.probe(getApplication<Application>(), uri).durationMs
            }
        }
        busy = null
        val (file, dur) = r.getOrNull() ?: return@launch say("Couldn't reverse this clip")
        if (dur <= 0) return@launch say("Couldn't reverse this clip")
        change { p -> p.copy(videoClips = p.videoClips.map {
            if (it.id != t.id) it else it.copy(uri = Uri.fromFile(file).toString(),
                sourceDurationMs = dur, trimStartMs = 0, trimEndMs = dur, cutout = Cutout(),
                keyframes = it.keyframes.map { k -> k.copy(timeMs = t.durationMs - k.timeMs) }.sortedBy { k -> k.timeMs })
        }) }
        announce("Reversed")
    }
}

fun freezeFrame() {
    val (i, c) = clipAt(playheadMs) ?: return say("Add a clip first")
    if (c.isImage) return say("Freeze needs a video clip")
    if (busy != null) return
    pause()
    val local = (playheadMs - offsetOf(i)).coerceIn(0L, c.durationMs)
    val cut = (c.trimStartMs + (local * c.speed).toLong()).coerceAtMost(c.trimEndMs - 1)
    viewModelScope.launch {
        busy = "Freezing frame…"
        val file = runCatching {
            withContext(Dispatchers.IO) { ClipRenderer.freezeFrame(getApplication<Application>(), c, cut) }
        }.getOrNull()
        busy = null
        if (file == null) return@launch say("Couldn't grab that frame")
        val still = VideoClip(uri = Uri.fromFile(file).toString(), name = "Freeze", isImage = true,
            sourceDurationMs = MediaProbe.MAX_IMAGE_DURATION_MS, trimStartMs = 0, trimEndMs = 2000,
            rotationDeg = c.rotationDeg, mirrorH = c.mirrorH).let { s -> c.poseAt(local).let { p ->
                s.copy(posX = p.posX, posY = p.posY, scale = p.scale, angleDeg = p.rotationDeg, opacity = p.opacity) } }
        val parts = when {
            local < MIN_MS -> listOf(still, c)
            c.durationMs - local < MIN_MS -> listOf(c, still)
            else -> listOf(c.copy(trimEndMs = cut), still,
                c.copy(id = newId(), trimStartMs = cut, transition = ClipTransition.NONE).shiftKeys(local))
        }
        change { p -> p.copy(videoClips = p.videoClips.flatMap { if (it.id == c.id) parts else listOf(it) }) }
        selection = Selection(Track.VIDEO, still.id)
        announce("Freeze frame added")
    }
}

// ---- Background removal ------------------------------------------------------------

var cutoutProgress by mutableStateOf<Float?>(null)
    private set
var cutoutStep by mutableStateOf("")
    private set
/** Id of the clip or overlay whose cutout options are open. */
var cutoutEditId by mutableStateOf<String?>(null)
private var cutoutJob: Job? = null

fun cutoutOf(id: String): Cutout? = project.videoClips.firstOrNull { it.id == id }?.cutout
    ?: project.overlays.firstOrNull { it.id == id }?.cutout

fun updateCutout(id: String, f: (Cutout) -> Cutout) = change("cut:$id") { p ->
    p.copy(videoClips = p.videoClips.map { if (it.id == id) it.copy(cutout = f(it.cutout)) else it },
        overlays = p.overlays.map { if (it.id == id) it.copy(cutout = f(it.cutout)) else it })
}

fun removeBackground() {
    if (cutoutJob?.isActive == true) return
    val o = selectedOverlay?.takeIf { it.kind == OverlayKind.MEDIA }
    val v = if (o == null) selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first") else null
    val id = o?.id ?: v!!.id
    val uri = Uri.parse(o?.uri ?: v!!.uri)
    val from = v?.trimStartMs ?: 0L
    val to = v?.trimEndMs ?: o!!.durationMs
    val old = cutoutOf(id) ?: return
    pause()
    cutoutJob = viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            val isImage = v?.isImage ?: withContext(Dispatchers.IO) { MediaProbe.probe(app, uri).isImage }
            if (AutoCutout.covers(old, from, if (isImage) from else to)) {
                updateCutout(id) { it.copy(removeBg = true) }
            } else {
                if (!isImage && to - from > 60_000) {
                    say("Trim to 60 s or less first")
                    return@launch
                }
                cutoutProgress = 0f
                val dir = withContext(Dispatchers.Default) {
                    AutoCutout.process(app, uri, isImage, from, to) { p, step ->
                        cutoutProgress = p
                        cutoutStep = step
                    }
                }
                updateCutout(id) { it.copy(removeBg = true, dir = dir.absolutePath, startMs = from, endMs = to) }
                announce("Background removed")
            }
            cutoutEditId = id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say("Couldn't remove the background")
        } finally {
            cutoutProgress = null
        }
    }
}

fun cancelCutout() {
    cutoutJob?.cancel()
    cutoutProgress = null
}

/** Moves a main-track clip after it was dragged [dxMs] along the timeline. */
fun moveClip(id: String, dxMs: Float) {
    val clips = project.videoClips
    val from = clips.indexOfFirst { it.id == id }
    if (from < 0) return
    val centers = videoOffsets.mapIndexed { i, start -> start + clips[i].durationMs / 2f }
    val target = centers[from] + dxMs
    val to = centers.indices.count { it != from && centers[it] < target }
    if (to == from) return
    change { p -> p.copy(videoClips = p.videoClips.toMutableList().also { it.add(to, it.removeAt(from)) }) }
    announce("Clip moved")
}

private inline fun tracked(label: String, block: () -> Unit) {
val before = project
block()
if (project !== before) announce(label)
}
fun setFilter(f: FilterPreset) {
change { it.copy(filter = f) }
announce("Filter: ${f.label}")
}
fun setEffect(e: EffectPreset) {
change { it.copy(effect = e) }
announce(if (e == EffectPreset.NONE) "Effect removed" else "Effect: ${e.label}")
}
/** Scans the picture (~1.5 s, with a visible scan animation), then applies the HD enhancement. */
fun runAiEnhance() {
if (project.videoClips.isEmpty()) return say("Add a video or photo first")
if (enhanceStage == EnhanceStage.Scanning) return
pause()
showBefore = false
enhanceJob?.cancel()
enhanceJob = viewModelScope.launch {
enhanceStage = EnhanceStage.Scanning
enhanceProgress = 0f
val steps = 50
for (i in 1..steps) {
delay(30)
enhanceProgress = i / steps.toFloat()
}
change { it.copy(aiEnhance = true, aiDenoise = true) }
enhanceStage = EnhanceStage.Done
announce("AI Enhance applied")
if (project.videoClips.any { !it.isImage }) {
seekTo(0)
play()
}
}
}
fun disableEnhance() {
enhanceJob?.cancel()
change { it.copy(aiEnhance = false, aiDenoise = false) }
enhanceStage = EnhanceStage.Idle
enhanceProgress = 0f
showBefore = false
announce("AI Enhance removed")
}
fun updateShowBefore(before: Boolean) {
showBefore = before
}
/** Keep the enhancement and hide the compare bar. */
fun acceptEnhance() {
showBefore = false
enhanceStage = EnhanceStage.Idle
}
fun setAdjustments(a: Adjustments) = change("adjust") { it.copy(adjustments = a) }
fun setDucking(on: Boolean, level: Float) = change("duck") { it.copy(autoDuck = on, duckLevel = level) }
fun setTextAnim(id: String, slot: Int, a: TextAnim) = change { p ->
    p.copy(overlays = p.overlays.map {
        if (it.id != id) it else when (slot) { 0 -> it.copy(animIn = a); 1 -> it.copy(animOut = a); else -> it.copy(animLoop = a) }
    })
}
private fun <T : Any> fetch(label: String, load: suspend () -> T?, apply: (T) -> Unit) {
    viewModelScope.launch {
        busy = label
        val result = runCatching { withContext(Dispatchers.IO) { load() } }.getOrNull()
        busy = null
        if (result == null) say("Couldn't load it. Check your connection or file.") else apply(result)
    }
}
fun setFont(id: String, family: String) = fetch("Loading font…", { OnlineLibrary.font(getApplication(), family) }) { path ->
    change { p -> p.copy(overlays = p.overlays.map { if (it.id == id) it.copy(fontName = path) else it }) }
}
fun addIconSticker(icon: String) = fetch("Loading sticker…", { OnlineLibrary.icon(getApplication(), icon) }) { file ->
    if (project.videoClips.isEmpty()) return@fetch say("Add a video or photo first")
    val o = newOverlay(OverlayKind.MEDIA, icon.substringAfter(':'), 3000L, Uri.fromFile(file).toString(), 0.5f, 0.5f).copy(scale = 0.6f)
    change { it.copy(overlays = it.overlays + o) }
    selection = Selection(Track.OVERLAY, o.id)
}
fun addLibraryMusic(track: OnlineLibrary.Track) = fetch("Loading music…", { OnlineLibrary.music(getApplication(), track) }) { file ->
    addSound(file, track.title, playheadMs)
}
fun importLut(uri: Uri) = fetch("Importing LUT…", { OnlineLibrary.lut(getApplication(), uri) }) { path ->
    setAdjustments(project.adjustments.copy(lutPath = path))
}
fun setAiEnhance(on: Boolean) = if (on) runAiEnhance() else disableEnhance()
fun setAiDenoise(on: Boolean) {
change { it.copy(aiDenoise = on) }
announce(if (on) "Denoise on" else "Denoise off")
}
fun setResolution(r: ExportResolution) = change { it.copy(resolution = r) }
fun setAspect(a: AspectRatio) = change { it.copy(aspect = a) }
fun toggleAspect() {
val next = if (project.aspect == AspectRatio.LANDSCAPE) AspectRatio.PORTRAIT else AspectRatio.LANDSCAPE
setAspect(next)
announce("Canvas ${next.label}")
}
// =====================================================================================
//  AI: auto captions and voice commands
// =====================================================================================
fun autoCaptions(preset: CaptionPreset = CaptionPreset.ENGLISH, style: CaptionStyle = CaptionStyle.POP) {
if (project.videoClips.none { !it.isImage }) return say("Add a video with speech first")
if (busy != null) return
pause()
viewModelScope.launch {
busy = "Generating captions…"
try {
val overlays = captions.generate(project, preset, style) { busy = it }
if (overlays.isEmpty()) {
say("No speech was detected")
} else {
change { it.copy(overlays = it.overlays + overlays) }
say("Added ${overlays.size} captions")
}
} catch (e: CancellationException) {
throw e
} catch (e: Throwable) {
say(e.message ?: "Captions failed")
} finally {
busy = null
}
}
}
var captionDialog by mutableStateOf(false)

fun openCaptionDialog() {
    if (project.videoClips.none { !it.isImage }) return say("Add a video with speech first")
    captionDialog = true
}

// ---- Pro FX (all free) and AI Magic Edit ------------------------------------------------

/** 1-tap: ramps a clip normal -> slow -> slowest -> slow -> normal, with frame interpolation on export. */
fun smoothSlowMo() {
    val target = selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first")
    if (target.isImage) return say("Slow-mo needs a video clip")
    if (target.speed != 1f) return say("This clip already has a speed set; reset it to 1x first")
    val span = target.sourceSpanMs
    if (span < 1500L) return say("Clip is too short for slow-mo")
    val cuts = doubleArrayOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0)
    val speeds = floatArrayOf(1f, 0.6f, 0.25f, 0.6f, 1f)
    val parts = speeds.indices.map { i ->
        target.copy(
transition = if (i == 0) target.transition else ClipTransition.NONE,
            id = newId(),
            trimStartMs = target.trimStartMs + (span * cuts[i]).toLong(),
            trimEndMs = if (i == speeds.lastIndex) target.trimEndMs else target.trimStartMs + (span * cuts[i + 1]).toLong(),
            speed = speeds[i]
        )
    }
    change { p ->
        p.copy(
            videoClips = p.videoClips.flatMap { if (it.id == target.id) parts else listOf(it) },
            smoothSlowMo = true
        )
    }
    selection = null
    announce("Smooth slow-mo applied")
}

/** Blurs the background around people, using the AutoCutout subject mask. */
fun toggleBokeh() {
    if (project.videoClips.isEmpty()) return say("Add a clip first")
    if (cutoutJob?.isActive == true) return
    if (project.bokeh) {
        change { p -> p.copy(bokeh = false, videoClips = p.videoClips.map {
            if (it.cutout.bgFillColor == "blur") it.copy(cutout = it.cutout.copy(removeBg = false, bgFillColor = "transparent")) else it
        }) }
        announce("Background blur off")
        return
    }
    pause()
    cutoutJob = viewModelScope.launch {
        try {
            val clips = SubjectBlur.apply(getApplication<Application>(), project.videoClips) { p, step ->
                cutoutProgress = p
                cutoutStep = step
            }
            // Merge by id so edits made while processing are kept.
            val masks = clips.associate { it.id to it.cutout }
            change { p -> p.copy(bokeh = true, videoClips = p.videoClips.map { c -> c.copy(cutout = masks[c.id] ?: c.cutout) }) }
            announce("Background blur on")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(e.message ?: "Couldn't blur the background")
        } finally {
            cutoutProgress = null
        }
    }
}

fun setStabilize(level: Int) {
    val c = selectedVideoClip ?: currentVideoClip ?: return say("Add a clip first")
    if (c.isImage) return say("Stabilize needs a video clip")
    change { p -> p.copy(videoClips = p.videoClips.map { if (it.id == c.id) it.copy(stabilize = level) else it }) }
    say(if (level == 0) "Stabilize off" else "Stabilize is applied on export")
}

fun setTextBackground(id: String, color: Int, opacity: Float, radius: Float) = change("bg:$id") { p ->
    p.copy(overlays = p.overlays.map { if (it.id == id) it.copy(bgColor = color, bgOpacity = opacity, bgRadius = radius) else it })
}

/** The clip frame under the playhead, for drawing the tracking box. */
suspend fun trackingFrame(): Bitmap? {
    val c = selectedVideoClip ?: currentVideoClip ?: return null
    if (c.isImage) return null
    pause()
    val start = videoOffsets[project.videoClips.indexOfFirst { it.id == c.id }]
    val at = c.trimStartMs + ((playheadMs - start).coerceIn(0L, c.durationMs) * c.speed).toLong()
    return withContext(Dispatchers.IO) {
        runCatching { MotionTracker.frame(getApplication<Application>(), Uri.parse(c.uri), at, c.rotationDeg, c.mirrorH) }.getOrNull()
    }
}

/** Follows [box] from the playhead to the clip's end and keyframes the layer [overlayId] along it. */
fun startTracking(box: RectF, frameW: Int, frameH: Int, overlayId: String) {
    val c = selectedVideoClip ?: currentVideoClip ?: return
    val o = project.overlays.firstOrNull { it.id == overlayId } ?: return
    if (cutoutJob?.isActive == true) return
    val clipStart = videoOffsets[project.videoClips.indexOfFirst { it.id == c.id }]
    val from = (playheadMs - clipStart).coerceIn(0L, c.durationMs)
    val span = minOf(c.durationMs - from, 60_000L)
    if (span < 200) return say("Move the playhead earlier in the clip")
    val times = (0L..span step 100L).toList()
    val aspect = project.aspect
    cutoutJob = viewModelScope.launch {
        try {
            cutoutStep = "Tracking…"
            val points = withContext(Dispatchers.Default) {
                MotionTracker.track(getApplication<Application>(), Uri.parse(c.uri),
                    times.map { c.trimStartMs + ((from + it) * c.speed).toLong() },
                    c.rotationDeg, c.mirrorH, box) { cutoutProgress = it }
            }
            val fit = minOf(aspect.w.toFloat() / frameW, aspect.h.toFloat() / frameH)
            fun onCanvas(i: Int): Pair<Float, Float> {
                val pose = c.poseAt(from + times[i])
                val x = (points[i].x - 0.5f) * frameW * fit * pose.scale
                val y = (points[i].y - 0.5f) * frameH * fit * pose.scale
                val rad = Math.toRadians(pose.rotationDeg.toDouble())
                val cos = kotlin.math.cos(rad).toFloat()
                val sin = kotlin.math.sin(rad).toFloat()
                return (pose.posX + (x * cos - y * sin) / aspect.w) to (pose.posY + (x * sin + y * cos) / aspect.h)
            }
            // At most about 60 keys, so the export expression stays short.
            val every = maxOf(2, times.size / 60)
            val start = o.poseAt((clipStart + from - o.startMs).coerceIn(0L, o.durationMs))
            val origin = onCanvas(0)
            val keys = times.indices.filter { it % every == 0 || it == times.lastIndex }.map {
                val at = onCanvas(it)
                start.copy(timeMs = times[it], posX = start.posX + at.first - origin.first, posY = start.posY + at.second - origin.second)
            }
            change { p -> p.copy(overlays = p.overlays.map {
                if (it.id == o.id) it.copy(startMs = clipStart + from, durationMs = c.durationMs - from, keyframes = keys) else it
            }) }
            selection = Selection(Track.OVERLAY, o.id)
            announce("Tracking added")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say("Couldn't track this area")
        } finally {
            cutoutProgress = null
        }
    }
}

fun toggleTransitions() {
    if (project.videoClips.isEmpty()) return say("Add a clip first")
    change { it.copy(transitions = !it.transitions) }
    announce(if (project.transitions) "Smooth transitions on (rendered on export)" else "Transitions off")
}

private suspend fun musicBeats(): List<Long> {
    val clip = project.audioClips.firstOrNull() ?: return emptyList()
    val peaks = waveforms[clip.uri]?.takeIf { it.isNotEmpty() }
        ?: WaveformExtractor.extract(getApplication(), Uri.parse(clip.uri))
    return MagicEdit.detectBeats(peaks, clip, project.videoDurationMs + 6000L)
}

fun toggleBeatFlash() {
    if (project.videoClips.isEmpty()) return say("Add a clip first")
    if (project.beatFlash) {
        change { it.copy(beatFlash = false) }
        return announce("Beat flash off")
    }
    viewModelScope.launch {
        val beats = project.beatMarkersMs.ifEmpty {
            musicBeats().ifEmpty { MagicEdit.gridBeats(project.videoDurationMs) }
        }
        change { it.copy(beatFlash = true, beatMarkersMs = beats) }
        announce("Beat flash on · ${beats.size} beats")
    }
}

/** One tap: trim silence, cut to the beat, vivid look, enhance, fade transitions. */
fun magicEdit(autoPlay: Boolean = true) {
    if (project.videoClips.isEmpty()) return say("Add clips or photos first")
    if (busy != null) return
    pause()
    viewModelScope.launch {
        busy = "AI Magic Edit: finding the best moments…"
        try {
            val beats = musicBeats()
            val edited = MagicEdit.run(getApplication(), project, beats)
            change { edited }
            announce("AI Magic Edit done")
            say(if (beats.isEmpty()) "Cuts synced to a 120 BPM beat. Add music for real beat sync." else "Cuts synced to your music")
            if (autoPlay) playTemplatePreview()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            say(e.message ?: "Magic Edit failed")
        } finally {
            busy = null
        }
    }
}

/** Offline Auto Edit: slow-motion opening and/or a clean, warm, lightly sharpened look. */
fun autoEdit(uri: Uri, slow: Boolean, clean: Boolean) = addMedia(listOf(uri)) {
    change { p ->
        val q = if (slow) p.copy(videoClips = SpeedRamp.slowStart(p.videoClips)) else p
        if (!clean) q else q.copy(
            filter = ColorLook.AUTO_FILTER,
            effect = EffectPreset.SHARPEN,
            adjustments = q.adjustments.copy(contrast = ColorLook.AUTO_CONTRAST)
        )
    }
    announce("Auto Edit done")
    playTemplatePreview()
}

/** Turns a spoken sentence into an editing action. */
fun handleVoiceCommand(raw: String) {
val t = raw.lowercase().trim()
when {
t.startsWith("add text") || t.startsWith("write") || t.startsWith("add title") -> {
val text = raw.trim().replace(Regex("^(add text|add title|write)\\s*", RegexOption.IGNORE_CASE), "")
if (text.isBlank()) say("Say the text after \"add text\"") else addText(text)
}
"auto caption" in t || "captions" in t || "subtitle" in t -> {
    val preset = when {
        "roman" in t -> CaptionPreset.ROMAN_URDU
        "urdu" in t -> CaptionPreset.URDU
        else -> CaptionPreset.ENGLISH
    }
    autoCaptions(preset, if ("glow" in t) CaptionStyle.GLOW else CaptionStyle.POP)
}
"magic" in t || "auto edit" in t -> magicEdit()
"beat sync" in t || "sync cuts" in t || "beat cut" in t -> magicEdit()
"beat flash" in t || "flash" in t -> toggleBeatFlash()
"bokeh" in t || "background blur" in t || "blur background" in t -> toggleBokeh()
"transition" in t -> toggleTransitions()
"cinematic" in t -> {
    setFilter(FilterPreset.WARM)
    setEffect(EffectPreset.VIGNETTE)
    setAdjustments(Adjustments(0f, 1.15f, 0.9f))
    announce("Cinematic look")
}
"smooth slow" in t || "slow motion" in t || "slow-mo" in t || "slowmo" in t -> smoothSlowMo()
"hd" in t || "clarity" in t || "auto enhance" in t -> runAiEnhance()
"split" in t || "cut here" in t -> split()
"duplicate" in t || "copy" in t -> duplicate()
"delete" in t || "remove" in t -> delete()
"undo" in t -> undo()
"redo" in t -> redo()
"pause" in t || "stop" in t -> pause()
"play" in t -> play()
"export" in t || "render" in t || "save video" in t -> startExport()
"enhance" in t -> setAiEnhance(true)
"denoise" in t || "noise" in t -> setAiDenoise(true)
"speed" in t || "faster" in t || "slower" in t || "slow" in t || "fast" in t -> {
val num = Regex("(\\d+(\\.\\d+)?)").find(t)?.value?.toFloatOrNull()
val target = when {
num != null -> num
"half" in t || "slow" in t -> 0.5f
"double" in t || "fast" in t -> 2f
else -> 1f
}
setSpeed(SPEEDS.minByOrNull { abs(it - target) } ?: 1f)
}
"filter" in t || "vivid" in t || "warm" in t || "cool" in t || "vintage" in t ||
"black and white" in t || "mono" in t -> {
val f = when {
"vivid" in t -> FilterPreset.VIVID
"warm" in t -> FilterPreset.WARM
"cool" in t -> FilterPreset.COOL
"vintage" in t -> FilterPreset.VINTAGE
"mono" in t || "black" in t -> FilterPreset.MONO
else -> FilterPreset.NONE
}
setFilter(f)
}
"blur" in t -> setEffect(EffectPreset.BLUR)
"sharpen" in t -> setEffect(EffectPreset.SHARPEN)
"vignette" in t -> setEffect(EffectPreset.VIGNETTE)
"grain" in t -> setEffect(EffectPreset.GRAIN)
else -> say("Didn't understand \"$raw\". Try: split, delete, speed 2x, add text hello, vivid filter")
}
}
// =====================================================================================
//  Export
// =====================================================================================
// =====================================================================================
//  Beat markers
// =====================================================================================
/** Adds a marker at the playhead, or removes the one that is already there. */
fun toggleBeatAtPlayhead() = tracked("Beat marker toggled") { doToggleBeatAtPlayhead() }
private fun doToggleBeatAtPlayhead() {
if (project.videoClips.isEmpty()) return say("Add a clip first")
val ph = playheadMs
val near = project.beatMarkersMs.firstOrNull { abs(it - ph) <= 150 }
change { p ->
p.copy(beatMarkersMs = if (near != null) p.beatMarkersMs - near else (p.beatMarkersMs + ph).sorted())
}
}
fun clearBeats() = tracked("Beats cleared") { change { it.copy(beatMarkersMs = emptyList()) } }
fun seekBeat(next: Boolean) {
val ph = playheadMs
val beats = project.beatMarkersMs
val target = if (next) beats.firstOrNull { it > ph + 50 } else beats.lastOrNull { it < ph - 50 }
if (target == null) say("No ${if (next) "next" else "previous"} beat marker") else seekTo(target)
}
/** Energy-based beat detection on the selected (or first) audio clip's waveform. */
fun autoBeats() {
val clip = selection?.takeIf { it.track == Track.AUDIO }
?.let { s -> project.audioClips.firstOrNull { it.id == s.id } }
?: project.audioClips.firstOrNull()
?: return say("Add an audio clip first")
val peaks = waveforms[clip.uri]
if (peaks == null || peaks.isEmpty()) return say("Still analysing the audio, try again in a moment")
val hopMs = 1000f / WaveformExtractor.PEAKS_PER_SECOND
val window = 10
val found = mutableListOf<Long>()
var last = -100
for (i in 1 until peaks.size - 1) {
val from = max(0, i - window)
val to = min(peaks.size - 1, i + window)
var sum = 0f
for (j in from..to) sum += peaks[j]
val mean = sum / (to - from + 1)
val v = peaks[i]
if (v > 0.12f && v > mean * 1.4f && v >= peaks[i - 1] && v >= peaks[i + 1] && i - last >= 6) {
val t = clip.startMs + (i * hopMs).toLong() - clip.trimStartMs
if (t >= clip.startMs && t < clip.endMs && t <= project.videoDurationMs) found += t
last = i
}
}
if (found.isEmpty()) return say("No clear beats found in this audio")
change { p -> p.copy(beatMarkersMs = (p.beatMarkersMs + found).distinct().sorted()) }
say("Added ${found.size} beat markers")
}
// =====================================================================================
//  Template Flex
// =====================================================================================
/** Publishes the current edit as a template. Creates the creator profile on the spot if needed. */
fun publishTemplate(
title: String, tags: List<String>, replaceable: List<Boolean>,
newName: String, newUsername: String, onDone: () -> Unit
) {
viewModelScope.launch {
try {
val existing = creator
val profile = if (existing != null && existing.isCreator) {
existing
} else {
val name = newName.trim()
val user = newUsername.trim().trimStart('@').lowercase()
.filter { it.isLetterOrDigit() || it == '.' || it == '_' }
if (name.isEmpty() || user.isEmpty()) return@launch say("Enter your creator name and username")
val p = (existing ?: CreatorProfile(name = name, username = user))
.copy(name = name, username = user, isCreator = true)
ServiceLocator.accounts.saveProfile(p)
p
}
ServiceLocator.templates.publish(buildTemplate(project, title.trim(), tags, replaceable, profile))
say("Published to Template Flex")
onDone()
} catch (e: CancellationException) {
throw e
} catch (e: Throwable) {
say(e.message ?: "Publishing failed")
}
}
}
fun startExport() {
if (project.videoClips.isEmpty()) return say("Add a clip before exporting")
if (exportState is ExportUi.Running) return
pause()
saveNow()
exportState = ExportUi.Running(0f)
exportJob = viewModelScope.launch {
val result = exporter.export(project) { progress -> exportState = ExportUi.Running(progress) }
exportState = result.fold(
onSuccess = { ExportUi.Done(it) },
onFailure = { e ->
if (e is CancellationException) ExportUi.Idle
else ExportUi.Failed(e.message ?: "Export failed")
}
)
}
}
fun cancelExport() {
exporter.cancel()
exportJob?.cancel()
exportState = ExportUi.Idle
}
fun dismissExport() {
if (exportState !is ExportUi.Running) exportState = ExportUi.Idle
}
override fun onCleared() {
recorder?.let { r -> runCatching { r.stop() }; r.release() }
runCatching { repo.upsert(project) }
if (exportState is ExportUi.Running) runCatching { exporter.cancel() }
runCatching { audio.releaseAll() }
runCatching { player.release() }
runCatching { songPlayer?.release() }
super.onCleared()
}
class Factory(private val app: Application, private val projectId: String) : ViewModelProvider.Factory {
@Suppress("UNCHECKED_CAST")
override fun <T : ViewModel> create(modelClass: Class<T>): T = EditorViewModel(app, projectId) as T
}
}
/** Like coerceIn, but never throws when the range is empty (returns the lower bound). */
private fun Long.clampSafe(lo: Long, hi: Long): Long = if (hi < lo) lo else coerceIn(lo, hi)
