package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class IdePalette(
    val background: Color = IdeBackground,
    val surface: Color = IdeSurface,
    val surfaceElevated: Color = IdeSurfaceElevated,
    val border: Color = IdeBorder,
    val primaryAccent: Color = IdePrimaryAccent,
    val aiAccent: Color = IdeAiAccent,
    val success: Color = IdeSuccess,
    val danger: Color = IdeDanger,
    val warning: Color = IdeWarning,
    val textPrimary: Color = IdeTextPrimary,
    val textMuted: Color = IdeTextMuted,
    val diffDeletedBg: Color = IdeDiffDeletedBg,
    val diffAddedBg: Color = IdeDiffAddedBg,
    val errorBlockBg: Color = IdeErrorBlockBg,
    val warningBlockBg: Color = IdeWarningBlockBg
)

val LocalIdePalette = staticCompositionLocalOf { IdePalette() }

private val IdeDarkColorScheme = darkColorScheme(
    primary = IdePrimaryAccent,
    onPrimary = IdeBackground,
    primaryContainer = IdeSurfaceElevated,
    onPrimaryContainer = IdePrimaryAccent,
    secondary = IdeAiAccent,
    onSecondary = IdeBackground,
    secondaryContainer = IdeSurfaceElevated,
    onSecondaryContainer = IdeAiAccent,
    tertiary = IdeSuccess,
    onTertiary = IdeBackground,
    background = IdeBackground,
    onBackground = IdeTextPrimary,
    surface = IdeSurface,
    onSurface = IdeTextPrimary,
    surfaceVariant = IdeSurfaceElevated,
    onSurfaceVariant = IdeTextMuted,
    outline = IdeBorder,
    outlineVariant = IdeBorder,
    error = IdeDanger,
    onError = IdeBackground,
    errorContainer = IdeErrorBlockBg,
    onErrorContainer = IdeDanger
)

val IdeShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun DroidForgeTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalIdePalette provides IdePalette()) {
        MaterialTheme(
            colorScheme = IdeDarkColorScheme,
            typography = AppTypography,
            shapes = IdeShapes,
            content = content
        )
    }
}
