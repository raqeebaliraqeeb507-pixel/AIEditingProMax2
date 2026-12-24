package com.aiediting.promax2.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioExtras(vm: EditorViewModel) {
    var query by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addAudio(uri)
    }
    DisposableEffect(Unit) { onDispose { vm.stopSongPreview() } }

    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { picker.launch(arrayOf("audio/*", "video/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("فون سے آڈیو / ویڈیو کی آواز")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("گانے کا نام") }, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { vm.searchSongs(query) }) { Text("سرچ") }
        }
        Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            vm.songs.forEach { song ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${song.title} · ${song.artist}", color = Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.previewSong(song) }) {
                        Text(if (vm.previewingSong == song.id) "■" else "▶")
                    }
                    TextButton(onClick = { vm.useSong(song) }) { Text("لگائیں") }
                }
            }
        }
        val selected = vm.selection?.takeIf { it.track == Track.AUDIO }?.id
        val clip = vm.project.audioClips.firstOrNull { it.id == selected } ?: vm.project.audioClips.lastOrNull()
        if (clip != null) key(clip.id) {
            var range by remember(clip.trimStartMs, clip.trimEndMs) {
                mutableStateOf(clip.trimStartMs.toFloat()..clip.trimEndMs.toFloat())
            }
            var start by remember(clip.startMs) { mutableFloatStateOf(clip.startMs.toFloat()) }
            fun apply() = vm.setSongRange(clip.id, range.start.toLong(), range.endInclusive.toLong(), start.toLong())
            Text("کاٹیں: %.1f – %.1f s".format(range.start / 1000, range.endInclusive / 1000), color = Color.White)
            RangeSlider(
                value = range, onValueChange = { range = it }, onValueChangeFinished = { apply() },
                valueRange = 0f..clip.sourceDurationMs.toFloat()
            )
            Text("ویڈیو میں شروع: %.1f s".format(start / 1000), color = Color.White)
            Slider(
                value = start, onValueChange = { start = it }, onValueChangeFinished = { apply() },
                valueRange = 0f..maxOf(vm.project.videoDurationMs.toFloat(), start, 1f)
            )
        }
    }
}
