package com.medread.ai.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val HighContrastYellow = Color(0xFFFFE600)
val HighContrastBlack = Color(0xFF000000)
val HighContrastWhite = Color(0xFFFFFFFF)
val MutedDark = Color(0xFF1A1A1A)
val DisabledDark = Color(0xFF2B2B2B)
val DisabledLight = Color(0xFFC7C7C7)

private val MedReadColorScheme = darkColorScheme(
    primary = HighContrastYellow,
    onPrimary = HighContrastBlack,
    primaryContainer = HighContrastYellow,
    onPrimaryContainer = HighContrastBlack,
    secondary = HighContrastYellow,
    onSecondary = HighContrastBlack,
    background = HighContrastBlack,
    onBackground = HighContrastWhite,
    surface = HighContrastBlack,
    onSurface = HighContrastWhite,
    surfaceVariant = MutedDark,
    onSurfaceVariant = HighContrastWhite,
    outline = HighContrastYellow,
    error = HighContrastYellow,
    onError = HighContrastBlack,
)

@Composable
fun MedReadTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MedReadColorScheme,
        typography = Typography(),
        content = content,
    )
}
