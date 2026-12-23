package com.aiediting.promax2.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.data.creator.TemplateTags
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.data.OverlayKind
import com.aiediting.promax2.ui.theme.EditorColors

/** "Post to Template Flex": title, tags, which clips users can replace, then publish. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PublishTemplateDialog(vm: EditorViewModel, onDismiss: () -> Unit) {
    val project = vm.project
    val clips = project.videoClips
    val creator = vm.creator
    val needsProfile = creator == null || !creator.isCreator

    var title by remember { mutableStateOf(project.name) }
    var name by remember { mutableStateOf(creator?.name ?: "") }
    var username by remember { mutableStateOf(creator?.username ?: "") }
    var tags by remember { mutableStateOf(setOf<String>()) }
    val replaceable = remember { mutableStateListOf<Boolean>().apply { repeat(clips.size) { add(true) } } }

    val canPublish = title.isNotBlank() && replaceable.any { it } &&
        (!needsProfile || (name.isNotBlank() && username.isNotBlank()))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = EditorColors.SurfaceHigh,
        title = { Text("Post to Template Flex", color = Color.White) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (needsProfile) {
                    Text(
                        "Set up your creator profile to publish.",
                        color = EditorColors.Cyan, fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, singleLine = true,
                        label = { Text("Creator name") }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = username, onValueChange = { username = it.filter { c -> !c.isWhitespace() } },
                        singleLine = true, prefix = { Text("@") },
                        label = { Text("Username") }, modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = title, onValueChange = { title = it }, singleLine = true,
                    label = { Text("Template title") }, modifier = Modifier.fillMaxWidth()
                )

                Text("Category / tags", color = Color.White, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TemplateTags.ALL.forEach { tag ->
                        FilterChip(
                            selected = tag in tags,
                            onClick = { tags = if (tag in tags) tags - tag else tags + tag },
                            label = { Text(tag) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = EditorColors.SurfaceHighest, labelColor = Color.White,
                                selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
                            )
                        )
                    }
                }

                Text("Clips users can replace", color = Color.White, fontSize = 13.sp)
                clips.forEachIndexed { i, c ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Clip ${i + 1} · ${formatTime(c.durationMs)} · ${if (c.isImage) "photo" else "video"}",
                            color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = replaceable[i], onCheckedChange = { replaceable[i] = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = EditorColors.Cyan, checkedThumbColor = Color.Black)
                        )
                    }
                }
                val skipped = project.overlays.count { it.kind == OverlayKind.MEDIA }
                Text(
                    "The package stores clip durations and speeds, filter and adjustments, effect, " +
                        "${project.overlays.size - skipped} text/sticker layers and ${project.beatMarkersMs.size} beat markers." +
                        (if (skipped > 0) " $skipped media overlay(s) are not included." else "") +
                        " If cloud sharing is on, your profile, cover and fixed clips are uploaded and visible to everyone.",
                    color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canPublish,
                onClick = {
                    vm.publishTemplate(title, TemplateTags.ALL.filter { it in tags }, replaceable.toList(), name, username, onDismiss)
                }
            ) { Text("Publish", color = if (canPublish) EditorColors.Cyan else Color(0xFF555555)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Color.White) } }
    )
}
