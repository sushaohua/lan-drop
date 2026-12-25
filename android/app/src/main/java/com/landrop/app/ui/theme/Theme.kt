package com.landrop.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val AccentBlue = Color(0xFF0066FF)
val AccentBlueDark = Color(0xFF3B82F6)
val SuccessGreen = Color(0xFF10B981)
val WarningAmber = Color(0xFFD97706)
val DangerRed = Color(0xFFEF4444)

data class LanDropColors(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentInk: Color,
    val bubbleOut: Color,
    val bubbleIn: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val danger: Color,
    val dangerSoft: Color
)

val LightLanDropColors = LanDropColors(
    isDark = false,
    canvas = Color(0xFFF3F5F8),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFEEF1F6),
    hairline = Color(0x140F172A),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B),
    accent = AccentBlue,
    accentSoft = Color(0xFFEAF2FF),
    accentInk = Color(0xFF004EC2),
    bubbleOut = Color(0xFFE8F1FF),
    bubbleIn = Color(0xFFFFFFFF),
    success = Color(0xFF10B981),
    successSoft = Color(0x1F10B981),
    warning = Color(0xFFD97706),
    danger = Color(0xFFEF4444),
    dangerSoft = Color(0x1AEF4444)
)

val DarkLanDropColors = LanDropColors(
    isDark = true,
    canvas = Color(0xFF0F1115),
    surface = Color(0xFF181C23),
    surfaceMuted = Color(0xFF222732),
    hairline = Color(0x14FFFFFF),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    accent = AccentBlueDark,
    accentSoft = Color(0x2E3B82F6),
    accentInk = Color(0xFF93C5FD),
    bubbleOut = Color(0xFF1B2A47),
    bubbleIn = Color(0xFF1D222B),
    success = Color(0xFF34D399),
    successSoft = Color(0x2434D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0x24F87171)
)

val LocalLanDropColors = staticCompositionLocalOf { LightLanDropColors }

private val LightMaterialScheme = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    background = Color(0xFFF3F5F8),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF1F6),
    onSurfaceVariant = Color(0xFF64748B),
    error = DangerRed,
    onError = Color.White
)

private val DarkMaterialScheme = darkColorScheme(
    primary = AccentBlueDark,
    onPrimary = Color.White,
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF181C23),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF222732),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFF87171),
    onError = Color.White
)

@Composable
fun LanDropTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkLanDropColors else LightLanDropColors
    val scheme = if (darkTheme) DarkMaterialScheme else LightMaterialScheme

    CompositionLocalProvider(LocalLanDropColors provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            content = content
        )
    }
}
