package com.aiediting.promax2.ui.home

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aiediting.promax2.data.Adjustments
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.EffectPreset
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.FilterPreset
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.ProjectRepository
import com.aiediting.promax2.data.SettingsStore
import com.aiediting.promax2.data.VideoClip
import com.aiediting.promax2.util.MediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Starting settings for a new project (used by templates and AI shortcuts). */
data class ProjectPreset(
    val title: String,
    val description: String,
    val aspect: AspectRatio? = null,
    val resolution: ExportResolution? = null,
    val filter: FilterPreset = FilterPreset.NONE,
    val effect: EffectPreset = EffectPreset.NONE,
    val adjustments: Adjustments = Adjustments(),
    val enhance: Boolean = false,
    val denoise: Boolean = false
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ProjectRepository(app)
    val settings = SettingsStore(app)

    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    fun refresh() {
        viewModelScope.launch {
            projects = withContext(Dispatchers.IO) { repo.loadAll() }
        }
    }

    fun rename(id: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.rename(id, name.trim()) }
            refresh()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.delete(id) }
            refresh()
        }
    }

    /** Creates a project from picked media, then calls [onCreated] with its id. */
    fun create(uris: List<Uri>, preset: ProjectPreset?, name: String? = null, onCreated: (String) -> Unit) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            busy = true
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
            if (clips.isEmpty()) {
                busy = false
                message = "Couldn't read the selected files"
                return@launch
            }
            val title = name ?: SimpleDateFormat("'Project' MMM d, HH:mm", Locale.getDefault()).format(Date())
            val project = Project(
                name = title,
                aspect = preset?.aspect ?: settings.defaultAspect,
                resolution = preset?.resolution ?: settings.defaultResolution,
                videoClips = clips,
                filter = preset?.filter ?: FilterPreset.NONE,
                effect = preset?.effect ?: EffectPreset.NONE,
                adjustments = preset?.adjustments ?: Adjustments(),
                aiEnhance = preset?.enhance ?: false,
                aiDenoise = preset?.denoise ?: false
            )
            val saved = runCatching { withContext(Dispatchers.IO) { repo.upsert(project) } }.isSuccess
            busy = false
            if (saved) onCreated(project.id) else message = "Couldn't save the project"
        }
    }
}
