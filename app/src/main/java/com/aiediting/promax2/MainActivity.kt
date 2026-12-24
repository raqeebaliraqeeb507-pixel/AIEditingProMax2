package com.aiediting.promax2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.aiediting.promax2.ui.editor.EditorScreen
import com.aiediting.promax2.ui.home.HomeRoot
import com.aiediting.promax2.ui.home.TAB_AI_LAB
import com.aiediting.promax2.ui.home.TAB_EDIT
import com.aiediting.promax2.ui.theme.AIEditingTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.startapp.sdk.adsbase.StartAppSDK.init(this, "211886407", false)
        enableEdgeToEdge()
        setContent {
            AIEditingTheme {
                AppRoot()
            }
        }
    }
}

/** Two destinations: the home shell (with its tabs) and the editor for one project. */
@Composable
private fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(TAB_EDIT) }
    var editorProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorAction by rememberSaveable { mutableStateOf<String?>(null) }

    val id = editorProjectId
    if (id == null) {
        HomeRoot(
            tab = tab,
            onTab = { tab = it },
            onOpenEditor = { projectId, action ->
                editorAction = action
                editorProjectId = projectId
            }
        )
    } else {
        EditorScreen(
            projectId = id,
            initialAction = editorAction,
            onClose = {
                editorProjectId = null
                editorAction = null
            },
            onOpenAiLab = {
                editorProjectId = null
                editorAction = null
                tab = TAB_AI_LAB
            }
        )
    }
}
