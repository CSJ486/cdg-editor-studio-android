package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = PhosphorCyan,
    onPrimary = StudioObsidian,
    primaryContainer = PhosphorCyanContainer,
    onPrimaryContainer = PhosphorCyan,
    secondary = VuAmber,
    onSecondary = StudioObsidian,
    secondaryContainer = VuAmberContainer,
    onSecondaryContainer = VuAmber,
    tertiary = DuetMagenta,
    onTertiary = StudioObsidian,
    tertiaryContainer = DuetMagentaContainer,
    onTertiaryContainer = DuetMagenta,
    background = StudioObsidian,
    onBackground = StudioTextPrimary,
    surface = StudioConsole,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioPanel,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioConsole,
    surfaceContainer = StudioPanel,
    surfaceContainerHigh = StudioPanelElevated,
    surfaceContainerHighest = StudioBorderSubtle,
    outline = StudioBorder,
    outlineVariant = StudioBorderSubtle,
    error = ClipCrimson,
    onError = StudioTextPrimary,
    errorContainer = ClipCrimsonContainer,
    onErrorContainer = ClipCrimson
)

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun CdgStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
