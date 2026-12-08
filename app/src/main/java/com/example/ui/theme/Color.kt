package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Core Obsidian Hardware Studio Surfaces
val StudioObsidian = Color(0xFF0E1014)
val StudioDeck = Color(0xFF151921)
val StudioPanel = Color(0xFF1C222D)
val StudioPanelHigh = Color(0xFF242C3A)
val StudioBorder = Color(0xFF2E384A)
val StudioBorderSubtle = Color(0xFF222938)

// Studio Signal Accents
val SignalCoral = Color(0xFFFF6B35)
val SignalCoralDark = Color(0xFF4A1B0A)
val PhosphorMint = Color(0xFF2CEAA3)
val PhosphorMintDark = Color(0xFF0B3B2A)
val StudioAmber = Color(0xFFFFB627)
val StudioAmberDark = Color(0xFF422C05)
val PitchViolet = Color(0xFF8B7CFF)
val PitchVioletDark = Color(0xFF241E4E)
val SignalCrimson = Color(0xFFFF4D6A)

// Text / Content Hierarchy
val StudioTextPrimary = Color(0xFFF3F6FC)
val StudioTextSecondary = Color(0xFF9AA6BC)
val StudioTextMuted = Color(0xFF66738A)

// Hardware Pad Accent Palette for Cut Samples
val SamplePadPalette = listOf(
    SignalCoral,       // 0: Signal Coral
    PhosphorMint,      // 1: Phosphor Mint
    StudioAmber,       // 2: Studio Amber
    PitchViolet,       // 3: Pitch Violet
    Color(0xFF38BDF8), // 4: Sky Cyan
    Color(0xFFF472B6)  // 5: Synth Rose
)

fun samplePadColor(index: Int): Color {
    val safe = ((index % SamplePadPalette.size) + SamplePadPalette.size) % SamplePadPalette.size
    return SamplePadPalette[safe]
}
