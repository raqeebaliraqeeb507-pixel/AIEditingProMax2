package com.aiediting.promax2.ui.me

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aiediting.promax2.App
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.SettingsStore
import com.aiediting.promax2.data.creator.CreatorProfile
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.formatTime
import com.aiediting.promax2.ui.common.CreatorAvatar
import com.aiediting.promax2.ui.common.formatCount
import com.aiediting.promax2.ui.theme.EditorColors
import com.aiediting.promax2.util.MediaProbe
import java.io.File

/** Me tab: Creator profile, Become a Creator, My Templates, plus defaults, AI settings and diagnostics. */
@Composable
fun MeScreen(settings: SettingsStore, onUseTemplate: (Template) -> Unit) {
    val vm: MeViewModel = viewModel()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab, containerColor = EditorColors.Background, contentColor = EditorColors.Cyan) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Profile") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("My Templates (${vm.myTemplates.size})") })
        }
        if (tab == 0) ProfileTab(vm, settings) else MyTemplatesTab(vm, onUseTemplate)
    }
}

// ---------------------------------------------------------------------------------------------
//  Profile tab
// ---------------------------------------------------------------------------------------------

@Composable
private fun ProfileTab(vm: MeViewModel, settings: SettingsStore) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Section("Creator profile")
        var editing by remember { mutableStateOf(false) }
        val profile = vm.profile
        if (vm.loaded) {
            if (profile == null || editing) {
                val context = LocalContext.current
                if (profile == null) Button(
                    onClick = {
                        vm.signInWithGoogle(context) {
                            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                ) { Text("Continue with Google", fontWeight = FontWeight.Bold) }
                Field("TikTok username or link (optional)", vm.tiktok) { vm.saveTiktok(it) }
                ProfileForm(
                    initial = profile,
                    onSave = { name, user, bio, avatar ->
                        vm.saveProfile(name, user, bio, avatar)
                        editing = false
                    },
                    onCancel = if (profile != null) ({ editing = false }) else null
                )
            } else {
                ProfileCard(vm, profile, onEdit = { editing = true })
            }
        }
        SettingsSection(settings)
    }
}

@Composable
private fun ProfileCard(vm: MeViewModel, p: CreatorProfile, onEdit: () -> Unit) {
    var confirmSignOut by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(EditorColors.Surface, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CreatorAvatar(p.name, p.avatarUri, 72.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Text(p.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("@${p.username}", color = EditorColors.Cyan, fontSize = 13.sp)
                if (p.isCreator) {
                    Text(
                        "CREATOR", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                            .background(EditorColors.Cyan, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }
        if (p.bio.isNotBlank()) Text(p.bio, color = Color(0xFFE0E0E0), fontSize = 13.sp)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat(formatCount(p.followers), "Followers")
            Stat(vm.myTemplates.size.toString(), "Templates")
            Stat(formatCount(vm.totalUses), "Template uses")
        }
        Text(
            "Followers update once cloud accounts are connected.",
            color = EditorColors.TextSecondary, fontSize = 10.sp
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Become a Creator", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Turn on to publish your edits to Template Flex.",
                    color = EditorColors.TextSecondary, fontSize = 11.sp
                )
            }
            Switch(
                checked = p.isCreator, onCheckedChange = { vm.setCreatorMode(it) },
                colors = SwitchDefaults.colors(checkedTrackColor = EditorColors.Cyan, checkedThumbColor = Color.Black)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEdit) { Text("Edit profile", color = EditorColors.Cyan) }
            OutlinedButton(onClick = { confirmSignOut = true }) { Text("Sign out", color = EditorColors.Danger) }
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = EditorColors.SurfaceHigh,
            title = { Text("Sign out?", color = Color.White) },
            text = {
                Text(
                    "This removes your profile from this device. Your published templates stay saved and " +
                        "reappear if you create a profile again.",
                    color = EditorColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.signOut(); confirmSignOut = false }) {
                    Text("Sign out", color = EditorColors.Danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel", color = Color.White) } }
        )
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(label, color = EditorColors.TextSecondary, fontSize = 11.sp)
    }
}

@Composable
private fun ProfileForm(
    initial: CreatorProfile?,
    onSave: (name: String, username: String, bio: String, avatarUri: String?) -> Unit,
    onCancel: (() -> Unit)?
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var bio by remember { mutableStateOf(initial?.bio ?: "") }
    var avatar by remember { mutableStateOf(initial?.avatarUri) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            MediaProbe.takePersistableRead(context, uri)
            avatar = uri.toString()
        }
    }

    Column(
        Modifier.fillMaxWidth().background(EditorColors.Surface, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            if (initial == null) "Create your Creator Profile" else "Edit profile",
            color = Color.White, fontWeight = FontWeight.SemiBold
        )
        if (initial == null) {
            Text(
                "Your profile is stored on this device.",
                color = EditorColors.TextSecondary, fontSize = 11.sp
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable { picker.launch(arrayOf("image/*")) }) {
                CreatorAvatar(name.ifBlank { "?" }, avatar, 72.dp)
            }
            Column(Modifier.padding(start = 14.dp)) {
                OutlinedButton(onClick = { picker.launch(arrayOf("image/*")) }) {
                    Text(if (avatar == null) "Choose avatar" else "Change avatar", color = EditorColors.Cyan)
                }
                if (avatar != null) {
                    TextButton(onClick = { avatar = null }) { Text("Remove", color = EditorColors.Danger) }
                }
            }
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it }, singleLine = true,
            label = { Text("Creator name") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = username,
            onValueChange = { username = it.filter { c -> c.isLetterOrDigit() || c == '.' || c == '_' } },
            singleLine = true, prefix = { Text("@") },
            label = { Text("Username") }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = bio, onValueChange = { bio = it.take(150) }, maxLines = 3,
            label = { Text("Bio") }, modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onSave(name, username, bio, avatar) },
                enabled = name.isNotBlank() && username.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
            ) { Text(if (initial == null) "Create profile" else "Save", fontWeight = FontWeight.Bold) }
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel", color = Color.White) }
        }
    }
}

// ---------------------------------------------------------------------------------------------
//  My Templates tab
// ---------------------------------------------------------------------------------------------

@Composable
private fun MyTemplatesTab(vm: MeViewModel, onUse: (Template) -> Unit) {
    var deleting by remember { mutableStateOf<Template?>(null) }
    val profile = vm.profile

    when {
        profile == null -> Hint("Create your Creator Profile on the Profile tab to publish templates.")
        vm.myTemplates.isEmpty() -> Hint(
            (if (!profile.isCreator) "Turn on Become a Creator first. " else "") +
                "Open any project, tap Post in the editor's top bar, and your template will appear here."
        )
        else -> LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "${vm.myTemplates.size} templates · ${formatCount(vm.totalUses)} total uses",
                    color = EditorColors.TextSecondary, fontSize = 12.sp
                )
            }
            items(vm.myTemplates, key = { it.id }) { t ->
                Column(
                    Modifier.fillMaxWidth().background(EditorColors.Surface, RoundedCornerShape(14.dp)).padding(14.dp)
                ) {
                    Text(t.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${t.slots.size} clips · ${formatTime(t.durationMs)} · ${formatCount(t.uses)} uses · ${t.aspect.label}",
                        color = EditorColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)
                    )
                    if (t.tags.isNotEmpty()) {
                        Text(t.tags.joinToString(" · "), color = EditorColors.Cyan, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(
                            onClick = { onUse(t) },
                            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
                        ) { Text("Use Template", fontWeight = FontWeight.Bold) }
                        OutlinedButton(onClick = { deleting = t }) { Text("Delete", color = EditorColors.Danger) }
                    }
                }
            }
        }
    }

    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = EditorColors.SurfaceHigh,
            title = { Text("Delete template?", color = Color.White) },
            text = { Text("\"${t.title}\" will be removed from Template Flex.", color = EditorColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = { vm.deleteTemplate(t.id); deleting = null }) {
                    Text("Delete", color = EditorColors.Danger)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = Color.White) } }
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = EditorColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(24.dp))
}

// ---------------------------------------------------------------------------------------------
//  Defaults, AI settings, diagnostics
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsSection(settings: SettingsStore) {
    var resolution by remember { mutableStateOf(settings.defaultResolution) }
    var aspect by remember { mutableStateOf(settings.defaultAspect) }

    var i2vKey by remember { mutableStateOf(settings.i2vKey) }
    var i2vModel by remember { mutableStateOf(settings.i2vModel) }
    var i2vBase by remember { mutableStateOf(settings.i2vBaseUrl) }
    var sttKey by remember { mutableStateOf(settings.sttKey) }
    var sttBase by remember { mutableStateOf(settings.sttBaseUrl) }
    var sttModel by remember { mutableStateOf(settings.sttModel) }
    var saved by remember { mutableStateOf(false) }
    var cloudBase by remember { mutableStateOf(settings.cloudBaseUrl) }
    var cloudKey by remember { mutableStateOf(settings.cloudAnonKey) }

    val chip = FilterChipDefaults.filterChipColors(
        containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
        selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
    )

    Section("New project defaults")
    Text("Export resolution", color = EditorColors.TextSecondary, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportResolution.values().forEach { r ->
            FilterChip(
                selected = resolution == r,
                onClick = { resolution = r; settings.defaultResolution = r },
                label = { Text(r.label) }, colors = chip
            )
        }
    }
    Text("Canvas", color = EditorColors.TextSecondary, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AspectRatio.values().forEach { a ->
            FilterChip(
                selected = aspect == a,
                onClick = { aspect = a; settings.defaultAspect = a },
                label = { Text(a.label) }, colors = chip
            )
        }
    }

    Section("AI Settings: Image-to-Video")
    Text(
        "Used by AI Video Generator and the AI-motion option of the Steering Wheel tool. " +
            "Works with fal.ai queue endpoints; change the model path to use another image-to-video model.",
        color = EditorColors.TextSecondary, fontSize = 12.sp
    )
    Field("API key", i2vKey, secret = true) { i2vKey = it }
    Field("Model path", i2vModel) { i2vModel = it }
    Field("Base URL", i2vBase) { i2vBase = it }

    Section("AI Settings: Auto Captions")
    Text("Any OpenAI Whisper-compatible /v1/audio/transcriptions endpoint.", color = EditorColors.TextSecondary, fontSize = 12.sp)
    Field("API key", sttKey, secret = true) { sttKey = it }
    Field("Base URL", sttBase) { sttBase = it }
    Field("Model", sttModel) { sttModel = it }

    androidx.compose.material3.OutlinedTextField(
        value = cloudBase, onValueChange = { cloudBase = it; saved = false }, singleLine = true,
        label = { Text("Cloud URL (https, optional)") }, modifier = Modifier.fillMaxWidth()
    )
    androidx.compose.material3.OutlinedTextField(
        value = cloudKey, onValueChange = { cloudKey = it; saved = false }, singleLine = true,
        label = { Text("Cloud anon key") }, modifier = Modifier.fillMaxWidth()
    )

    Button(
        onClick = {
            settings.i2vKey = i2vKey
            settings.i2vModel = i2vModel
            settings.i2vBaseUrl = i2vBase
            settings.sttKey = sttKey
            settings.sttBaseUrl = sttBase
            settings.sttModel = sttModel
            settings.cloudBaseUrl = cloudBase
            settings.cloudAnonKey = cloudKey
            saved = true
        },
        colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black),
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (saved) "Saved" else "Save AI settings", fontWeight = FontWeight.Bold) }

    Text(
        "Keys are stored on this device only and sent only to the endpoints above.",
        color = EditorColors.TextSecondary, fontSize = 11.sp
    )

    Section("Diagnostics")
    CrashReport()

    Text(
        "AI Editing Pro Max 2  ·  v0.1.0",
        color = EditorColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun Section(title: String) {
    Text(
        title, color = EditorColors.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth()
    )
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth()
    )
}

/** Shows the stack trace of the last crash (saved by App's uncaught-exception handler). */
@Composable
private fun CrashReport() {
    val context = LocalContext.current
    val file = remember { File(context.filesDir, App.CRASH_FILE) }
    var text by remember { mutableStateOf(if (file.exists()) file.readText() else "") }

    if (text.isBlank()) {
        Text("No crash recorded.", color = EditorColors.TextSecondary, fontSize = 12.sp)
        return
    }
    SelectionContainer {
        Text(
            text.take(3000), color = EditorColors.TextSecondary, fontSize = 10.sp,
            modifier = Modifier
                .fillMaxWidth().heightIn(max = 220.dp)
                .background(EditorColors.Surface, RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState()).padding(8.dp)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Crash report", text))
            },
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
        ) { Text("Copy") }
        Button(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(send, "Share crash report"))
            },
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.SurfaceHigh, contentColor = Color.White)
        ) { Text("Share") }
        Button(
            onClick = { file.delete(); text = "" },
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.SurfaceHigh, contentColor = Color.White)
        ) { Text("Clear") }
    }
}

