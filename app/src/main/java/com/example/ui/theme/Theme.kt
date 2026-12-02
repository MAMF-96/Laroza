package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LarozaDarkScheme = darkColorScheme(
    primary = CrimsonRose,
    onPrimary = AlabasterText,
    primaryContainer = CrimsonRoseContainer,
    onPrimaryContainer = CrimsonRoseSoft,
    secondary = CrimsonRoseSoft,
    onSecondary = ObsidianBackground,
    secondaryContainer = ObsidianSurfaceElevated,
    onSecondaryContainer = AlabasterText,
    tertiary = ChampagneGold,
    onTertiary = ObsidianBackground,
    tertiaryContainer = ChampagneGoldContainer,
    onTertiaryContainer = ChampagneGold,
    background = ObsidianBackground,
    onBackground = AlabasterText,
    surface = ObsidianSurface,
    onSurface = AlabasterText,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = MutedSilver,
    outline = SubtleBorder,
    surfaceContainerHigh = ObsidianSurfaceElevated,
    surfaceContainerHighest = ObsidianSurfaceBright
)

private val LarozaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LarozaTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LarozaDarkScheme,
        typography = LarozaTypography,
        shapes = LarozaShapes,
        content = content
    )
}
