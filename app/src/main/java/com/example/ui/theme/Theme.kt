package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = CinemaAmber,
    onPrimary = Color(0xFF1A1100),
    primaryContainer = CinemaAmberContainerDark,
    onPrimaryContainer = CinemaAmberBright,
    secondary = StudioIndigoLight,
    onSecondary = Color(0xFF0E1030),
    secondaryContainer = StudioIndigoContainerDark,
    onSecondaryContainer = Color(0xFFE0E7FF),
    tertiary = StudioEmerald,
    onTertiary = Color(0xFF002116),
    background = StudioDarkBg,
    onBackground = TextPrimaryDark,
    surface = StudioDarkSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = StudioDarkSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = StudioDarkBorder,
    outlineVariant = Color(0xFF232836),
    error = StudioCoralDark,
    onError = Color(0xFF2B0606)
)

private val StudioLightColorScheme = lightColorScheme(
    primary = CinemaAmberDeep,
    onPrimary = Color.White,
    primaryContainer = CinemaAmberContainerLight,
    onPrimaryContainer = Color(0xFF451A03),
    secondary = StudioIndigo,
    onSecondary = Color.White,
    secondaryContainer = StudioIndigoContainerLight,
    onSecondaryContainer = Color(0xFF1E1B4B),
    tertiary = StudioEmerald,
    onTertiary = Color.White,
    background = StudioLightBg,
    onBackground = TextPrimaryLight,
    surface = StudioLightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = StudioLightSurfaceElevated,
    onSurfaceVariant = TextSecondaryLight,
    outline = StudioLightBorder,
    outlineVariant = Color(0xFFE6E7EC),
    error = StudioCoralError,
    onError = Color.White
)

val StoryStudioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun StoryStudioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StoryStudioTypography,
        shapes = StoryStudioShapes,
        content = content
    )
}
