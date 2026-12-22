package com.aiediting.promax2.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aiediting.promax2.data.VoiceEffect

/** Volume/mute for the selected audio or video clip; fades and voice effects for audio. */
@Composable
internal fun SoundDialog(vm: EditorViewModel, onDismiss: () -> Unit) {
    val audio = vm.selectedAudioClip
    val video = if (audio == null) vm.selectedVideoClip ?: vm.currentVideoClip else null
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text(audio?.name ?: video?.name ?: "No clip") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (audio != null) {
                    Level(audio.volume, audio.muted,
                        { v -> vm.updateAudio(audio.id) { it.copy(volume = v) } },
                        { m -> vm.updateAudio(audio.id) { it.copy(muted = m) } })
                    Fade("Fade in", audio.fadeInMs) { ms -> vm.updateAudio(audio.id) { it.copy(fadeInMs = ms) } }
                    Fade("Fade out", audio.fadeOutMs) { ms -> vm.updateAudio(audio.id) { it.copy(fadeOutMs = ms) } }
                    Text("Voice effect")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VoiceEffect.values().forEach { e ->
                            FilterChip(selected = audio.voiceEffect == e, label = { Text(e.label) },
                                onClick = { vm.updateAudio(audio.id) { it.copy(voiceEffect = e) } })
                        }
                    }
                } else if (video != null && !video.isImage) {
                    Level(video.volume, video.muted,
                        { v -> vm.updateVideoSound(video.id) { it.copy(volume = v) } },
                        { m -> vm.updateVideoSound(video.id) { it.copy(muted = m) } })
                } else Text("Select an audio or video clip on the timeline")
            }
        }
    )
}

@Composable
private fun Level(volume: Float, muted: Boolean, onVolume: (Float) -> Unit, onMute: (Boolean) -> Unit) {
    Text("Volume ${(volume * 100).toInt()}%")
    Slider(value = volume, onValueChange = onVolume, valueRange = 0f..1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Mute ")
        Switch(checked = muted, onCheckedChange = onMute)
    }
}

@Composable
private fun Fade(label: String, ms: Long, onChange: (Long) -> Unit) {
    Text("$label ${ms / 100 / 10f} s")
    Slider(value = ms.toFloat(), onValueChange = { onChange(it.toLong()) }, valueRange = 0f..5000f)
}
