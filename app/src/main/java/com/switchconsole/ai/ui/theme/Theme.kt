package com.switchconsole.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object NocColors {
    val Background = Color(0xFF151719)
    val Surface = Color(0xFF1E2124)
    val SurfaceVariant = Color(0xFF292D31)
    val TerminalBg = Color(0xFF101214)
    val Border = Color(0xFF373D42)

    val Cyan = Color(0xFF9BC3FF)
    val CyanDim = Color(0xFF447CC3)
    val Emerald = Color(0xFF52B894)
    val Amber = Color(0xFFE7B773)
    val Crimson = Color(0xFFFF8A83)
    val Purple = Color(0xFFA9BBCE)

    val TextPrimary = Color(0xFFF2F4F6)
    val TextSecondary = Color(0xFFBDC4CB)
    val TextMuted = Color(0xFF99A4AF)
}

private val NocDarkColorScheme = darkColorScheme(
    primary = NocColors.Cyan,
    onPrimary = Color(0xFF041322),
    primaryContainer = Color(0xFF0C3654),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = NocColors.Emerald,
    onSecondary = Color(0xFF032016),
    tertiary = NocColors.Amber,
    background = NocColors.Background,
    onBackground = NocColors.TextPrimary,
    surface = NocColors.Surface,
    onSurface = NocColors.TextPrimary,
    surfaceVariant = NocColors.SurfaceVariant,
    onSurfaceVariant = NocColors.TextSecondary,
    outline = NocColors.Border,
    error = NocColors.Crimson,
    onError = Color.White
)

@Composable
fun SwitchConsoleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NocDarkColorScheme,
        content = content
    )
}
