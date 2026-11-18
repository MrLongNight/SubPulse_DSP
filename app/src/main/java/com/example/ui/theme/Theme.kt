package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkStudioColorScheme = darkColorScheme(
    primary = StudioCyan,
    onPrimary = StudioOledBlack,
    primaryContainer = StudioCyanDim,
    onPrimaryContainer = StudioTextPrimary,
    secondary = StudioPurple,
    onSecondary = StudioOledBlack,
    secondaryContainer = StudioPurpleDim,
    onSecondaryContainer = StudioTextPrimary,
    tertiary = StudioSignalRed,
    background = StudioOledBlack,
    onBackground = StudioTextPrimary,
    surface = StudioCardAnthracite,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = StudioTextSecondary,
    outline = StudioBorderSubtle
)

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkStudioColorScheme,
        typography = Typography,
        content = content
    )
}
