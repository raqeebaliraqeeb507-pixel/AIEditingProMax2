package com.aiediting.promax2.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object EditorColors {
    val Background = Color(0xFF0F0F0F)
    val Surface = Color(0xFF1A1A1A)
    val SurfaceHigh = Color(0xFF242424)
    val SurfaceHighest = Color(0xFF2E2E2E)
    val Outline = Color(0xFF3A3A3A)
    val Cyan = Color(0xFF25F4EE)
    val CyanDim = Color(0xFF138A87)
    val White = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF9A9A9A)
    val Danger = Color(0xFFFF4D4D)
    val TrackVideo = Color(0xFF2A2A2A)
    val TrackAudio = Color(0xFF1F5E5C)
    val TrackText = Color(0xFF6C4DFF)
    val TrackSticker = Color(0xFFFF8A3D)
    val TrackMedia = Color(0xFF2D7DFF)
}

private val ProDarkScheme = darkColorScheme(
    primary = EditorColors.Cyan,
    onPrimary = Color.Black,
    secondary = EditorColors.White,
    onSecondary = Color.Black,
    background = EditorColors.Background,
    onBackground = EditorColors.TextPrimary,
    surface = EditorColors.Surface,
    onSurface = EditorColors.TextPrimary,
    surfaceVariant = EditorColors.SurfaceHigh,
    onSurfaceVariant = EditorColors.TextSecondary,
    outline = EditorColors.Outline,
    error = EditorColors.Danger
)

private val ProTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

/** The app is always dark, like CapCut. */
@Composable
fun AIEditingTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val unused = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = ProDarkScheme,
        typography = ProTypography,
        content = content
    )
}
