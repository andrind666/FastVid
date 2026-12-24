package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val FastVidDarkColorScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = OnCyan,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanAccent,
    secondary = CyanAccentDim,
    onSecondary = OnCyan,
    secondaryContainer = StudioSurfaceHigh,
    onSecondaryContainer = CrispWhite,
    tertiary = SuccessMint,
    onTertiary = OnCyan,
    background = StudioBackground,
    onBackground = CrispWhite,
    surface = StudioSurface,
    onSurface = CrispWhite,
    surfaceVariant = StudioSurfaceContainer,
    onSurfaceVariant = SlateText,
    surfaceContainerLowest = StudioBackground,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceContainer,
    surfaceContainerHigh = StudioSurfaceHigh,
    surfaceContainerHighest = StudioSurfaceHighest,
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle,
    error = ErrorCoral,
    onError = StudioBackground,
    errorContainer = ErrorContainer,
    onErrorContainer = ErrorCoral,
)

private val FastVidShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun FastVidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FastVidDarkColorScheme,
        typography = FastVidTypography,
        shapes = FastVidShapes,
        content = content,
    )
}
