package com.aiediting.promax2.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private val AVATAR_COLORS = listOf(
    Color(0xFF7C4DFF), Color(0xFFE040FB), Color(0xFF29B6F6), Color(0xFF26A69A),
    Color(0xFFFF8A3D), Color(0xFFEF5350), Color(0xFF66BB6A), Color(0xFFFFB300)
)

/** Round avatar: the picked photo, or the creator's initials on a colour derived from the name. */
@Composable
fun CreatorAvatar(name: String, avatarUri: String?, size: Dp, modifier: Modifier = Modifier) {
    val shape = CircleShape
    if (avatarUri != null) {
        AsyncImage(
            model = avatarUri, contentDescription = name, contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(shape)
        )
    } else {
        val initials = name.trim().split(" ").filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
        Box(
            modifier.size(size).clip(shape).background(AVATAR_COLORS[Math.floorMod(name.hashCode(), AVATAR_COLORS.size)]),
            contentAlignment = Alignment.Center
        ) {
            Text(initials, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.38f).sp)
        }
    }
}

/** 1250 -> "1.3K", 2_400_000 -> "2.4M". */
fun formatCount(n: Int): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000f)
    n >= 10_000 -> "${n / 1000}K"
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", n / 1000f)
    else -> n.toString()
}
