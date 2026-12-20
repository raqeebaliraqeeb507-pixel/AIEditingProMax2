package com.aiediting.promax2.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.data.AspectRatio
import com.aiediting.promax2.data.ExportResolution
import com.aiediting.promax2.data.SettingsStore
import com.aiediting.promax2.ui.theme.EditorColors

/** Project defaults plus the API configuration used by Auto Captions and the image-to-video tools. */
@Composable
fun MeScreen(settings: SettingsStore) {
    var resolution by remember { mutableStateOf(settings.defaultResolution) }
    var aspect by remember { mutableStateOf(settings.defaultAspect) }

    var i2vKey by remember { mutableStateOf(settings.i2vKey) }
    var i2vModel by remember { mutableStateOf(settings.i2vModel) }
    var i2vBase by remember { mutableStateOf(settings.i2vBaseUrl) }
    var sttKey by remember { mutableStateOf(settings.sttKey) }
    var sttBase by remember { mutableStateOf(settings.sttBaseUrl) }
    var sttModel by remember { mutableStateOf(settings.sttModel) }
    var saved by remember { mutableStateOf(false) }

    val chip = FilterChipDefaults.filterChipColors(
        containerColor = EditorColors.SurfaceHigh, labelColor = Color.White,
        selectedContainerColor = EditorColors.Cyan, selectedLabelColor = Color.Black
    )

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Me", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)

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
        Text(
            "Any OpenAI Whisper-compatible /v1/audio/transcriptions endpoint.",
            color = EditorColors.TextSecondary, fontSize = 12.sp
        )
        Field("API key", sttKey, secret = true) { sttKey = it }
        Field("Base URL", sttBase) { sttBase = it }
        Field("Model", sttModel) { sttModel = it }

        Button(
            onClick = {
                settings.i2vKey = i2vKey
                settings.i2vModel = i2vModel
                settings.i2vBaseUrl = i2vBase
                settings.sttKey = sttKey
                settings.sttBaseUrl = sttBase
                settings.sttModel = sttModel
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
            color = EditorColors.TextSecondary, fontSize = 11.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title, color = EditorColors.Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .background(Color.Transparent, RoundedCornerShape(0.dp))
    )
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth()
    )
}

/** Shows the stack trace of the last crash (saved by App's uncaught-exception handler). */
@Composable
private fun CrashReport() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val file = remember { java.io.File(context.filesDir, com.aiediting.promax2.App.CRASH_FILE) }
    var text by remember { mutableStateOf(if (file.exists()) file.readText() else "") }

    if (text.isBlank()) {
        Text("No crash recorded.", color = EditorColors.TextSecondary, fontSize = 12.sp)
        return
    }
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(
            text.take(3000),
            color = EditorColors.TextSecondary, fontSize = 10.sp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .background(EditorColors.Surface, RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, text)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Share crash report"))
            },
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
        ) { Text("Share") }
        Button(
            onClick = { file.delete(); text = "" },
            colors = ButtonDefaults.buttonColors(containerColor = EditorColors.SurfaceHigh, contentColor = Color.White)
        ) { Text("Clear") }
    }
}
