package com.aiediting.promax2

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiediting.promax2.ui.theme.AIEditingTheme
import com.aiediting.promax2.ui.theme.EditorColors
import java.io.File

/**
 * Shown after an unhandled crash. Runs in the separate ":crash" process (see the manifest), so it
 * survives the death of the main process. Displays the full stack trace with Copy / Share / Restart.
 */
class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val report = runCatching { File(filesDir, App.CRASH_FILE).readText() }
            .getOrDefault("No crash report was found.")
        setContent {
            AIEditingTheme {
                CrashScreen(
                    report = report,
                    onRestart = { restartApp() },
                    onClose = { closeApp() }
                )
            }
        }
    }

    private fun restartApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        Process.killProcess(Process.myPid())
    }

    private fun closeApp() {
        finishAffinity()
        Process.killProcess(Process.myPid())
    }
}

@Composable
private fun CrashScreen(report: String, onRestart: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)

    Column(
        Modifier
            .fillMaxSize()
            .background(EditorColors.Background)
            .systemBarsPadding()
            .padding(16.dp)
    ) {
        Text("The app crashed", color = EditorColors.Danger, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "Tap Copy Error and send it to the developer. Scroll to see the full trace.",
            color = EditorColors.TextSecondary, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
        )

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(EditorColors.Surface, RoundedCornerShape(10.dp))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            SelectionContainer {
                Text(
                    report,
                    color = Color(0xFFE0E0E0),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    softWrap = false
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Crash report", report))
                    Toast.makeText(context, "Error copied to clipboard", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = EditorColors.Cyan, contentColor = Color.Black)
            ) { Text("Copy Error", fontWeight = FontWeight.Bold) }

            OutlinedButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "AI Editing Pro Max 2 crash report")
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(Intent.createChooser(send, "Share crash report"))
                },
                modifier = Modifier.weight(1f)
            ) { Text("Share", color = EditorColors.Cyan) }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onRestart, modifier = Modifier.weight(1f)) {
                Text("Restart app", color = Color.White)
            }
            OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) {
                Text("Close", color = EditorColors.Danger)
            }
        }
    }
}
