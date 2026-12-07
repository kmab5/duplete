package com.kmab.duplete

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ThemeMode(val label: String) { System("system"), Dark("dark"), Light("light") }

/**
 * The kmab palette. Accents carry meaning: purple marks the active or suggested item,
 * green a file that stays, amber a decision that is still open, red a file marked for removal.
 */
@Immutable
internal data class DupleteColors(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val line2: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accentText: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val keep: Color,
    val open: Color,
    val remove: Color,
    val removeSoft: Color,
) {
    companion object {
        val Ink = DupleteColors(true, Color(0xFF0E0E11), Color(0xFF17171B), Color(0xFF1E1E24), Color(0xFF2A2A31),
            Color(0xFF3A3A44), Color(0xFFEDEBE4), Color(0xFF9A9AA6), Color(0xFFC373FF), Color(0xFFC373FF),
            Color(0xFF2B1F3A), Color(0xFF0E0E11), Color(0xFF3DE08A), Color(0xFFF5C451), Color(0xFFFF6B6B),
            Color(0xFF3A1D1F))
        val Paper = DupleteColors(false, Color(0xFFF4F1EA), Color(0xFFFBF9F4), Color(0xFFEDE9DF), Color(0xFFDDD8CC),
            Color(0xFFC9C3B5), Color(0xFF17171B), Color(0xFF5E5E68), Color(0xFFB24BFF), Color(0xFF8231C0),
            Color(0xFFEBDDF9), Color(0xFF0E0E11), Color(0xFF207549), Color(0xFF7E652A), Color(0xFFBA3C36),
            Color(0xFFF6DEDA))
    }
}

internal val LocalColors = staticCompositionLocalOf { DupleteColors.Ink }

internal object Type {
    private val ui = FontFamily(
        Font(R.font.space_grotesk_regular, FontWeight.Normal),
        Font(R.font.space_grotesk_medium, FontWeight.Medium),
        Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
    )
    private val telemetry = FontFamily(Font(R.font.space_mono_regular), Font(R.font.space_mono_bold, FontWeight.Bold))

    private fun style(size: Int, height: Int, weight: FontWeight = FontWeight.Normal, mono: Boolean = false) =
        TextStyle(fontFamily = if (mono) telemetry else ui, fontSize = size.sp, lineHeight = height.sp, fontWeight = weight)

    val display = style(34, 38, FontWeight.SemiBold).copy(letterSpacing = (-0.8).sp)
    val headline = style(22, 28, FontWeight.SemiBold).copy(letterSpacing = (-0.2).sp)
    val title = style(17, 23, FontWeight.SemiBold)
    val body = style(15, 22)
    val label = style(14, 18, FontWeight.Medium)
    val small = style(13, 18)
    /** Measurements: sizes, bitrates, durations and counts. */
    val mono = style(12, 17, mono = true)
    val stat = style(20, 24, FontWeight.Bold, mono = true)

    val material = Typography(
        displayLarge = display, displayMedium = display, displaySmall = display,
        headlineLarge = headline, headlineMedium = headline, headlineSmall = headline,
        titleLarge = title, titleMedium = title, titleSmall = label,
        bodyLarge = body, bodyMedium = body, bodySmall = small,
        labelLarge = label, labelMedium = small, labelSmall = mono,
    )
}

internal object Space {
    val gutter = 20.dp
    val wideGutter = 32.dp
    val section = 32.dp
    /** Between blocks that belong to one list. */
    val item = 8.dp
    /** Between a heading and what it introduces. */
    val lead = 12.dp
    val maxContent = 760.dp
}

private val shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp))

internal val colors: DupleteColors
    @Composable @ReadOnlyComposable get() = LocalColors.current

@Composable
internal fun DupleteTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val c = if (dark) DupleteColors.Ink else DupleteColors.Paper
    // The paper theme's green and red are dark enough to need light text.
    val onStrong = if (dark) c.onAccent else Color.White
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.text,
        secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.text,
        tertiary = c.keep, onTertiary = onStrong,
        background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
        surfaceVariant = c.surface2, onSurfaceVariant = c.muted, surfaceTint = c.surface,
        surfaceContainerLowest = c.bg, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface2, surfaceContainerHighest = c.surface2,
        outline = c.line2, outlineVariant = c.line,
        error = c.remove, onError = onStrong, errorContainer = c.removeSoft, onErrorContainer = c.text,
        inverseSurface = c.text, inverseOnSurface = c.bg,
    )
    CompositionLocalProvider(LocalColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = Type.material, shapes = shapes, content = content)
    }
}
