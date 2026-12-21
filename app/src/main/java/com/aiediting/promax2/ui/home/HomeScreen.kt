package com.aiediting.promax2.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.aiediting.promax2.data.Project
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.ailab.AILabScreen
import com.aiediting.promax2.ui.ailab.LabTool
import com.aiediting.promax2.ui.me.MeScreen
import com.aiediting.promax2.ui.theme.EditorColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val TAB_EDIT = 0
const val TAB_TEMPLATES = 1
const val TAB_AI_LAB = 2
const val TAB_ME = 3

/** What to do once the user has picked media for a new project. */
private data class PendingCreate(val preset: ProjectPreset?, val action: String?, val template: Template? = null)

/**
 * Bottom-navigation shell: Edit, Templates, AI Lab, Me.
 * [onOpenEditor] receives the project id and an optional first action ("CAPTIONS" / "VOICE").
 */
@Composable
fun HomeRoot(
    tab: Int,
    onTab: (Int) -> Unit,
    onOpenEditor: (projectId: String, action: String?) -> Unit
) {
    val vm: HomeViewModel = viewModel()
    val snackbar = remember { SnackbarHostState() }
    var pending by remember { mutableStateOf<PendingCreate?>(null) }
    var previewing by remember { mutableStateOf<Template?>(null) }
    var labTool by rememberSaveable { mutableIntStateOf(LabTool.STEERING.ordinal) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val p = pending
        pending = null
        if (p != null && uris.isNotEmpty()) {
            if (p.template != null) {
                vm.createFromTemplate(p.template, uris) { id -> onOpenEditor(id, "PLAY_TEMPLATE") }
            } else {
                vm.create(uris, p.preset) { id -> onOpenEditor(id, p.action) }
            }
        }
    }
    fun pickFor(preset: ProjectPreset?, action: String?) {
        pending = PendingCreate(preset, action)
        picker.launch(arrayOf("video/*", "image/*"))
    }

    fun pickForTemplate(t: Template) {
        pending = PendingCreate(null, null, t)
        vm.message = "Pick ${t.replaceableCount} photo(s) or video(s) for \"${t.title}\""
        picker.launch(arrayOf("video/*", "image/*"))
    }

    LaunchedEffect(Unit) { vm.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.message = null
        }
    }

    Scaffold(
        containerColor = EditorColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = EditorColors.Background) {
                val items = listOf(
                    Triple("Edit", Icons.Filled.ContentCut, TAB_EDIT),
                    Triple("Templates", Icons.Filled.Dashboard, TAB_TEMPLATES),
                    Triple("AI Lab", Icons.Filled.AutoAwesome, TAB_AI_LAB),
                    Triple("Me", Icons.Filled.Person, TAB_ME)
                )
                items.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { onTab(index) },
                        icon = { Icon(icon, label) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = EditorColors.Cyan,
                            selectedTextColor = EditorColors.Cyan,
                            unselectedIconColor = EditorColors.TextSecondary,
                            unselectedTextColor = EditorColors.TextSecondary,
                            indicatorColor = EditorColors.SurfaceHigh
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                TAB_EDIT -> EditTab(
                    vm = vm,
                    onNewProject = { pickFor(null, null) },
                    onOpenProject = { onOpenEditor(it, null) },
                    onAiVideo = { labTool = LabTool.PHOTO_TO_VIDEO.ordinal; onTab(TAB_AI_LAB) },
                    onSteering = { labTool = LabTool.STEERING.ordinal; onTab(TAB_AI_LAB) },
                    onCaptions = { pickFor(null, "CAPTIONS") },
                    onEnhance = {
                        pickFor(
                            ProjectPreset(
                                title = "AI Enhancer", description = "",
                                resolution = com.aiediting.promax2.data.ExportResolution.K4
                            ),
                            "ENHANCE"
                        )
                    },
                    onVoice = { pickFor(null, "VOICE") }
                )
                TAB_TEMPLATES -> TemplatesScreen(onOpen = { previewing = it })
                TAB_AI_LAB -> AILabScreen(
                    initialTool = LabTool.values()[labTool],
                    onEditVideo = { uri: Uri ->
                        vm.create(listOf(uri), null, "AI video") { id -> onOpenEditor(id, null) }
                    },
                    onEnhance = { uri: Uri ->
                        vm.create(
                            listOf(uri),
                            ProjectPreset(
                                title = "AI Enhance", description = "",
                                resolution = com.aiediting.promax2.data.ExportResolution.K4
                            ),
                            "AI Enhance"
                        ) { id -> onOpenEditor(id, "ENHANCE") }
                    }
                )
                TAB_ME -> MeScreen(vm.settings, onUseTemplate = { previewing = it })
            }
            previewing?.let { t ->
                TemplatePreviewDialog(
                    t = t,
                    onClose = { previewing = null },
                    onUse = { previewing = null; pickForTemplate(t) }
                )
            }
            if (vm.busy) {
                Box(
                    Modifier.fillMaxSize().background(Color(0x99000000)).clickable(enabled = true) {},
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(color = EditorColors.Cyan) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
//  Edit tab
// ---------------------------------------------------------------------------------------------

private data class Shortcut(val label: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
private fun EditTab(
    vm: HomeViewModel,
    onNewProject: () -> Unit,
    onOpenProject: (String) -> Unit,
    onAiVideo: () -> Unit,
    onSteering: () -> Unit,
    onCaptions: () -> Unit,
    onEnhance: () -> Unit,
    onVoice: () -> Unit
) {
    var renaming by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }

    val shortcuts = listOf(
        Shortcut("AI Video\nGenerator", Icons.Filled.MovieCreation, onAiVideo),
        Shortcut("Steering\nWheel", Icons.Filled.RotateRight, onSteering),
        Shortcut("Auto\nCaptions", Icons.Filled.ClosedCaption, onCaptions),
        Shortcut("AI Enhancer\n4K", Icons.Filled.HighQuality, onEnhance),
        Shortcut("Voice-to-\nEdit", Icons.Filled.Mic, onVoice)
    )

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                "AI Editing Pro Max 2",
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 20.dp, top = 16.dp)
            )
        }
        item { NewProjectButton(onNewProject) }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(shortcuts) { s -> ShortcutChip(s) }
            }
        }
        item {
            Text(
                "Recent Projects",
                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)
            )
        }
        if (vm.projects.isEmpty()) {
            item {
                Text(
                    "No projects yet. Tap New Project to start editing.",
                    color = EditorColors.TextSecondary, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
        items(vm.projects, key = { it.id }) { p ->
            ProjectRow(
                p,
                onOpen = { onOpenProject(p.id) },
                onRename = { renaming = p },
                onDelete = { deleting = p }
            )
        }
    }

    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = EditorColors.SurfaceHigh,
            title = { Text("Rename project", color = Color.White) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { vm.rename(p.id, name); renaming = null }, enabled = name.isNotBlank()) {
                    Text("Save", color = EditorColors.Cyan)
                }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel", color = Color.White) } }
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = EditorColors.SurfaceHigh,
            title = { Text("Delete project?", color = Color.White) },
            text = { Text("\"${p.name}\" will be removed from this app. Your original media is not touched.", color = EditorColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = { vm.delete(p.id); deleting = null }) { Text("Delete", color = EditorColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = Color.White) } }
        )
    }
}

@Composable
private fun NewProjectButton(onClick: () -> Unit) {
    val glow by rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
        label = "glowAlpha"
    )
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 24.dp)
            .height(76.dp)
            .drawBehind {
                // Soft cyan halo: stacked translucent rounded rects.
                for (i in 0 until 5) {
                    val grow = (4 + i * 5).dp.toPx()
                    drawRoundRect(
                        color = EditorColors.Cyan.copy(alpha = glow * 0.10f),
                        topLeft = Offset(-grow, -grow),
                        size = Size(size.width + 2 * grow, size.height + 2 * grow),
                        cornerRadius = CornerRadius(24.dp.toPx() + grow)
                    )
                }
            }
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.horizontalGradient(listOf(EditorColors.Cyan, Color(0xFF7DF9FF))))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Add, null, tint = Color.Black, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(8.dp))
            Text("New Project", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ShortcutChip(s: Shortcut) {
    Column(
        Modifier
            .width(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(EditorColors.Surface)
            .clickable { s.onClick() }
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(EditorColors.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) { Icon(s.icon, s.label, tint = EditorColors.Cyan, modifier = Modifier.size(22.dp)) }
        Text(
            s.label, color = Color.White, fontSize = 11.sp, lineHeight = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp), maxLines = 2
        )
    }
}

@Composable
private fun ProjectRow(p: Project, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val first = p.videoClips.firstOrNull()
    val date = remember(p.updatedAt) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(p.updatedAt))
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(112.dp).height(68.dp).clip(RoundedCornerShape(10.dp)).background(EditorColors.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) {
            if (first != null) {
                val request = remember(first.uri) {
                    ImageRequest.Builder(context).data(first.uri).apply {
                        if (!first.isImage) videoFrameMillis(first.trimStartMs)
                    }.build()
                }
                AsyncImage(
                    model = request, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                )
            }
            Text(
                formatTime(p.videoDurationMs),
                color = Color.White, fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(p.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${formatTime(p.videoDurationMs)}  ·  ${p.resolution.label}  ·  ${p.aspect.label}",
                color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)
            )
            Text(date, color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Options", tint = Color.White) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(
                    text = { Text("Delete", color = EditorColors.Danger) },
                    onClick = { menu = false; onDelete() }
                )
            }
        }
    }
}
