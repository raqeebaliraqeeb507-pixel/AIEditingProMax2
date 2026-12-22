package com.aiediting.promax2.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.aiediting.promax2.data.Cutout
import com.aiediting.promax2.util.AutoCutout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** Live composited frame; skips frames rather than falling behind. */
@Composable
internal fun CutoutImage(
    cutout: Cutout, sourceMs: () -> Long, opaque: Boolean, filter: ColorFilter?,
    modifier: Modifier, scale: ContentScale = ContentScale.Fit
) {
    var bitmap by remember(cutout.dir) { mutableStateOf<android.graphics.Bitmap?>(null) }
    val time by rememberUpdatedState(sourceMs)
    LaunchedEffect(cutout) {
        val count = AutoCutout.count(cutout.dir)
        snapshotFlow { AutoCutout.frameAt(cutout, time(), count) }.conflate().collect { n ->
            bitmap = withContext(Dispatchers.Default) { AutoCutout.compose(cutout, n, opaque) }
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = scale, colorFilter = filter) }
}

@Composable
internal fun CutoutDialog(vm: EditorViewModel) {
    val id = vm.cutoutEditId ?: return
    val c = vm.cutoutOf(id) ?: return
    AlertDialog(
        onDismissRequest = { vm.cutoutEditId = null },
        confirmButton = { TextButton(onClick = { vm.cutoutEditId = null }) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = { vm.updateCutout(id) { it.copy(removeBg = false) }; vm.cutoutEditId = null }) {
                Text("Restore background")
            }
        },
        title = { Text("Cutout") },
        text = {
            Column {
                Text("Edge feather")
                Slider(value = c.bgFeather, onValueChange = { v -> vm.updateCutout(id) { it.copy(bgFeather = v) } })
                Text("Outline")
                Chips(listOf("None" to 0, "Cyan" to 1, "White" to 2), c.cutoutOutline) { v ->
                    vm.updateCutout(id) { it.copy(cutoutOutline = v) }
                }
                Text("Background")
                Chips(listOf("Transparent" to "transparent", "Blurred" to "blur", "Black" to "#000000",
                    "White" to "#FFFFFF", "Green" to "#00B140", "Blue" to "#1E5BFF"), c.bgFillColor) { v ->
                    vm.updateCutout(id) { it.copy(bgFillColor = v) }
                }
            }
        }
    )
}

@Composable
private fun <T> Chips(options: List<Pair<String, T>>, selected: T, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (label, value) ->
            FilterChip(selected = selected == value, onClick = { onPick(value) }, label = { Text(label) })
        }
    }
}
