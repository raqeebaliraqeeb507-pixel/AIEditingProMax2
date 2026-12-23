package com.aiediting.promax2.ui.ailab
import android.graphics.BitmapFactory
import android.content.Context
import java.security.MessageDigest
import android.app.Application
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aiediting.promax2.ai.MotionSpec
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aiediting.promax2.ai.ImageToVideoClient
import com.aiediting.promax2.ai.SteeringParams
import com.aiediting.promax2.ai.SteeringWheelEngine
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.SettingsStore
import com.aiediting.promax2.export.ExportEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
enum class LabTool(val title: String, val subtitle: String) {
STEERING("Steering Wheel", "Viral spin transition with motion blur"),
PHOTO_TO_VIDEO("Photo to Video", "Animate a photo with an AI video model"),
ENHANCE("AI Enhance Video", "Scan, sharpen & brighten with Before / After")
}
class AILabViewModel(app: Application) : AndroidViewModel(app) {
val settings = SettingsStore(app)
private val engine = SteeringWheelEngine(app)
private val i2v = ImageToVideoClient(app)
private val exporter = ExportEngine(app)
// ---- Steering wheel options ----------------------------------------------------------
var photoA by mutableStateOf<Uri?>(null)
var photoB by mutableStateOf<Uri?>(null)
var holdSec by mutableFloatStateOf(1.8f)
var turns by mutableIntStateOf(1)
var clockwise by mutableStateOf(true)
var blurFrames by mutableIntStateOf(7)
var aspect by mutableStateOf(AspectRatio.PORTRAIT)
var resolution by mutableStateOf(ExportResolution.P720)
var useAiMotion by mutableStateOf(false)
var aiPrompt by mutableStateOf("")
// ---- Photo to Video options ----------------------------------------------------------
var singlePhoto by mutableStateOf<Uri?>(null)
var singlePrompt by mutableStateOf("")
/** Spoken verbatim by the on-device voice; blank means a silent video. */
var spokenText by mutableStateOf("")
var durationSec by mutableIntStateOf(5)
/** The English prompt that was actually sent to the video API. */
var translatedPrompt by mutableStateOf("")
private set
var apiFailed by mutableStateOf(false)
private set
private val keys = app.getSharedPreferences("video_api", Context.MODE_PRIVATE)
var apiKey by mutableStateOf(keys.getString("gemini_key", "").orEmpty())
private set
fun saveApiKey(value: String) {
    apiKey = value.trim()
    keys.edit().putString("gemini_key", apiKey).apply()
    error = null
    apiFailed = false
}
// ---- AI Enhance options ---------------------------------------------------------------
var enhanceMedia by mutableStateOf<Uri?>(null)
// ---- Job state -----------------------------------------------------------------------
var running by mutableStateOf(false)
private set
var status by mutableStateOf("")
private set
/** 0..1, or -1 while the length of the step is unknown. */
var progress by mutableFloatStateOf(0f)
private set
var resultUri by mutableStateOf<Uri?>(null)
private set
var error by mutableStateOf<String?>(null)
private set
// ---- Live generation stage -------------------------------------------------------------
/** The most recently rendered frame (shown under the laser beam while generating). */
var previewFrame by mutableStateOf<ImageBitmap?>(null)
private set
var stageSource by mutableStateOf<Uri?>(null)
private set
/** Effects detected in the prompt, e.g. ["Rain", "Zoom out"]. */
var detected by mutableStateOf<List<String>>(emptyList())
private set
var outputAspect by mutableFloatStateOf(9f / 16f)
private set
/** True when the result is a draft in the cache (not yet exported to Movies). */
var resultDraft by mutableStateOf(false)
private set
private var draftFile: File? = null
private var publishedUri: Uri? = null
private var job: Job? = null
private fun onFrame(b: Bitmap) {
outputAspect = b.width / b.height.toFloat()
previewFrame = b.asImageBitmap()
}
fun clearResult() {
resultUri = null
error = null
apiFailed = false
translatedPrompt = ""
resultDraft = false
previewFrame = null
}
/** Saves the draft to Movies/AIEditingProMax2 (once) and hands back its Uri. */
fun exportDraft(onDone: (Uri) -> Unit) {
publishedUri?.let { onDone(it); return }
val f = draftFile ?: return
viewModelScope.launch {
try {
val u = withContext(Dispatchers.IO) { exporter.publish(f) }
publishedUri = u
status = "Saved to Movies/AIEditingProMax2."
onDone(u)
} catch (e: CancellationException) {
throw e
} catch (e: Throwable) {
error = e.message ?: "Couldn't save the video"
}
}
}
fun cancel() {
engine.cancel()
job?.cancel()
running = false
status = "Cancelled"
progress = 0f
previewFrame = null
}
fun generateSteering() {
val a = photoA
if (a == null) {
error = "Pick at least one photo."
return
}
val photos = listOfNotNull(a, photoB)
val motion = if (useAiMotion) aiPrompt.ifBlank { "smooth cinematic push-in" } else null
val params = SteeringParams(
holdSec = holdSec, turns = turns, clockwise = clockwise, blurFrames = blurFrames,
aspect = aspect, resolution = resolution
)
stageSource = a
detected = if (motion != null) MotionSpec.parse(motion).labels else listOf("Steering wheel spin")
launchJob { _ ->
val sources = photos.map { SteeringWheelEngine.Source(it, motion) }
engine.render(
sources, params,
onFrame = { onFrame(it) },
onStatus = { status = it },
onProgress = { progress = it }
).getOrThrow()
}
}
fun generatePhotoToVideo() {
val photo = singlePhoto
if (photo == null) {
error = "Pick a photo first."
return
}
stageSource = photo
val prompt = singlePrompt.trim()
val words = spokenText
val seconds = durationSec
val key = apiKey
translatedPrompt = ""
detected = listOf("${seconds}s") + if (words.isNotBlank()) listOf("Speech") else emptyList()
launchJob(draft = true) { work ->
val hash = MessageDigest.getInstance("SHA-256")
    .digest("omni\u0000$photo\u0000$prompt\u0000$words\u0000$seconds".toByteArray())
    .joinToString("") { "%02x".format(it) }
val root = File(getApplication<Application>().cacheDir, "p2v_cache").apply { mkdirs() }
val cached = File(root, "$hash.mp4")
val english = File(root, "$hash.txt")
if (cached.length() > 0L) {
    translatedPrompt = if (english.exists()) english.readText() else ""
    draftFile = cached
    return@launchJob Uri.fromFile(cached)
}
status = "Translating your prompt..."
progress = -1f
// A retry reuses the saved translation, so finished clips still match it.
translatedPrompt = when {
    english.exists() -> english.readText()
    prompt.isEmpty() -> "Subtle natural motion with a slow cinematic push-in"
    else -> i2v.translate(key, prompt)
}
english.writeText(translatedPrompt)
val jpg = withContext(Dispatchers.IO) { exporter.prepareImage(photo, work, "p2v", 1280) }
val segments = File(root, hash)
val mp4 = i2v.generate(
    key, jpg, translatedPrompt, words, seconds, segments, work,
    onFrame = { b -> viewModelScope.launch { onFrame(b) } },
    onProgress = { progress = it },
    onStatus = { status = it }
)
outputAspect = withContext(Dispatchers.IO) {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(jpg.absolutePath, o)
    if (o.outWidth > o.outHeight * 1.1f) 16f / 9f else 9f / 16f
}
withContext(Dispatchers.IO) {
    val partial = File(cached.path + ".part")
    mp4.copyTo(partial, overwrite = true)
    check(partial.renameTo(cached)) { "Couldn't save the video" }
    segments.deleteRecursively()
}
draftFile = cached
Uri.fromFile(cached)
}
}
private fun launchJob(draft: Boolean = false, block: suspend (File) -> Uri) {
if (running) return
running = true
error = null
apiFailed = false
resultUri = null
resultDraft = false
publishedUri = null
draftFile = null
previewFrame = null
progress = 0f
job = viewModelScope.launch {
val work = File(getApplication<Application>().cacheDir, "lab_${System.currentTimeMillis()}")
.apply { mkdirs() }
try {
resultUri = block(work)
resultDraft = draft
status = if (draft) "Your video is ready." else "Done. Saved to Movies/AIEditingProMax2."
} catch (e: CancellationException) {
throw e
} catch (e: Throwable) {
error = e.message ?: e.javaClass.simpleName
apiFailed = e is ImageToVideoClient.ApiException
} finally {
work.deleteRecursively()
running = false
progress = 0f
}
}
}
override fun onCleared() {
engine.cancel()
super.onCleared()
}
}

