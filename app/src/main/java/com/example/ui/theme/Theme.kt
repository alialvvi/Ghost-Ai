package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val GhostDarkColorScheme = darkColorScheme(
    primary = GhostCrimson,
    onPrimary = GhostWhite,
    primaryContainer = GhostCrimsonDeep,
    onPrimaryContainer = GhostWhite,
    secondary = GhostCharcoalElevated,
    onSecondary = GhostWhite,
    secondaryContainer = GhostCharcoal,
    onSecondaryContainer = GhostSilver,
    tertiary = GhostCrimsonBright,
    onTertiary = GhostPureBlack,
    background = GhostPureBlack,
    onBackground = GhostWhite,
    surface = GhostObsidian,
    onSurface = GhostWhite,
    surfaceVariant = GhostCharcoal,
    onSurfaceVariant = GhostSilver,
    surfaceContainerLowest = GhostPureBlack,
    surfaceContainerLow = GhostObsidian,
    surfaceContainer = GhostCharcoal,
    surfaceContainerHigh = GhostCharcoalElevated,
    outline = GhostSurfaceBorder,
    outlineVariant = GhostDimGrey,
    error = GhostCrimsonBright,
    onError = GhostPureBlack
)

val GhostShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun GhostAiTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = GhostDarkColorScheme,
        typography = GhostTypography,
        shapes = GhostShapes,
        content = content
    )
}
