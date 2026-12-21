package com.aiediting.promax2.ui.ailab

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    private val i2v = ImageToVideoClient(settings)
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

    val aiKeyMissing: Boolean get() = settings.i2vKey.isBlank()

    private var job: Job? = null

    fun clearResult() {
        resultUri = null
        error = null
    }

    fun cancel() {
        engine.cancel()
        job?.cancel()
        running = false
        status = "Cancelled"
        progress = 0f
    }

    fun generateSteering() {
        val a = photoA
        if (a == null) {
            error = "Pick at least one photo."
            return
        }
        if (useAiMotion && aiKeyMissing) {
            error = "Add your image-to-video API key in Me > AI Settings, or turn off AI motion."
            return
        }
        val photos = listOfNotNull(a, photoB)
        val params = SteeringParams(
            holdSec = holdSec, turns = turns, clockwise = clockwise, blurFrames = blurFrames,
            aspect = aspect, resolution = resolution
        )
        launchJob { work ->
            val sources = photos.mapIndexed { i, uri ->
                if (useAiMotion) {
                    progress = -1f
                    status = "Photo ${i + 1}: preparing…"
                    val jpg = withContext(Dispatchers.IO) { exporter.prepareImage(uri, work, "ai_in_$i", 1280) }
                    val clip = i2v.generate(jpg, aiPrompt, work) { status = "Photo ${i + 1}: $it" }
                    SteeringWheelEngine.Source(uri, clip)
                } else {
                    SteeringWheelEngine.Source(uri)
                }
            }
            progress = 0f
            status = "Rendering the steering-wheel transition…"
            engine.render(sources, params) { progress = it }.getOrThrow()
        }
    }

    fun generatePhotoToVideo() {
        val photo = singlePhoto
        if (photo == null) {
            error = "Pick a photo first."
            return
        }
        if (aiKeyMissing) {
            error = "Add your image-to-video API key in Me > AI Settings first."
            return
        }
        launchJob { work ->
            progress = -1f
            status = "Preparing photo…"
            val jpg = withContext(Dispatchers.IO) { exporter.prepareImage(photo, work, "p2v", 1280) }
            val mp4 = i2v.generate(jpg, singlePrompt, work) { status = it }
            status = "Saving…"
            withContext(Dispatchers.IO) { exporter.publish(mp4) }
        }
    }

    private fun launchJob(block: suspend (File) -> Uri) {
        if (running) return
        running = true
        error = null
        resultUri = null
        progress = 0f
        job = viewModelScope.launch {
            val work = File(getApplication<Application>().cacheDir, "lab_${System.currentTimeMillis()}")
                .apply { mkdirs() }
            try {
                resultUri = block(work)
                status = "Done. Saved to Movies/AIEditingProMax2."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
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
