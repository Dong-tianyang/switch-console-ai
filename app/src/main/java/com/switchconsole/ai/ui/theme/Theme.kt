package com.switchconsole.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object NocColors {
    val Background = Color(0xFF0B111E)
    val Surface = Color(0xFF121B2E)
    val SurfaceVariant = Color(0xFF1A253C)
    val TerminalBg = Color(0xFF060A12)
    val Border = Color(0xFF263552)

    val Cyan = Color(0xFF38BDF8)
    val CyanDim = Color(0xFF0EA5E9)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Crimson = Color(0xFFEF4444)
    val Purple = Color(0xFFA78BFA)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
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
