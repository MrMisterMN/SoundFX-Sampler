package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ChopLabDarkColorScheme = darkColorScheme(
    primary = SignalCoral,
    onPrimary = StudioObsidian,
    primaryContainer = SignalCoralDark,
    onPrimaryContainer = SignalCoral,
    secondary = PhosphorMint,
    onSecondary = StudioObsidian,
    secondaryContainer = PhosphorMintDark,
    onSecondaryContainer = PhosphorMint,
    tertiary = StudioAmber,
    onTertiary = StudioObsidian,
    tertiaryContainer = StudioAmberDark,
    onTertiaryContainer = StudioAmber,
    background = StudioObsidian,
    onBackground = StudioTextPrimary,
    surface = StudioDeck,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioPanel,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioDeck,
    surfaceContainer = StudioPanel,
    surfaceContainerHigh = StudioPanelHigh,
    surfaceContainerHighest = StudioBorder,
    outline = StudioBorder,
    outlineVariant = StudioBorderSubtle,
    error = SignalCrimson,
    onError = StudioObsidian
)

private val ChopLabShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ChopLabTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ChopLabDarkColorScheme,
        typography = ChopLabTypography,
        shapes = ChopLabShapes,
        content = content
    )
}
