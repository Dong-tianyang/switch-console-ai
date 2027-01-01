package com.switchconsole.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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


internal object WorkbenchColors {
    val Background = Color(0xFFF5F7FA)
    val Surface = Color.White
    val SurfaceVariant = Color(0xFFE5EDFA)
    val TerminalBg = Color(0xFFF2F6FB)
    val Border = Color(0xFFD6DFEB)
    val Cyan = Color(0xFF1B58CB)
    val Emerald = Color(0xFF087555)
    val Amber = Color(0xFF8C510C)
    val Crimson = Color(0xFFAC342E)
    val Purple = Color(0xFF3F5C81)
    val TextPrimary = Color(0xFF192736)
    val TextSecondary = Color(0xFF455569)
    val TextMuted = Color(0xFF617185)
}

@Composable
internal fun WorkbenchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = WorkbenchColors.Cyan,
            secondary = WorkbenchColors.Emerald,
            surface = WorkbenchColors.Surface,
            onSurface = WorkbenchColors.TextPrimary,
            surfaceVariant = WorkbenchColors.SurfaceVariant,
            onSurfaceVariant = WorkbenchColors.TextSecondary,
            outline = WorkbenchColors.Border,
        ),
        content = content
    )
}
