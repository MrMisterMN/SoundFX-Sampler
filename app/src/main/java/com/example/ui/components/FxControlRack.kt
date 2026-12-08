package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.PitchViolet
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val PitchPresets = listOf(-12f, -7f, -5f, -2f, 0f, 2f, 5f, 7f, 12f)
private val ReverbPresets = listOf(
    "Dry" to (0f to 0.45f),
    "Room" to (0.28f to 0.42f),
    "Hall" to (0.52f to 0.68f),
    "Space" to (0.78f to 0.88f)
)

/**
 * Unified hardware-style FX module (Pitch Shift, Stereo Studio Reverb, Reverse)
 * shared by both the Imported Track Slicer and the Precision Sample Editor.
 */
@Composable
fun StudioFxRack(
    pitchSemitones: Float,
    reverbMix: Float,
    reverbRoomSize: Float,
    reverse: Boolean,
    onPitchChange: (Float) -> Unit,
    onReverbMixChange: (Float) -> Unit,
    onReverbRoomSizeChange: (Float) -> Unit,
    onToggleReverse: () -> Unit,
    onResetFx: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val hasActiveFx = abs(pitchSemitones) > 0.05f || reverbMix > 0.01f || reverse

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StudioDeck)
            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Reverse toggle + Reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "PITCH · REVERB · REVERSE",
                style = MonoBadgeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = reverse,
                    onClick = onToggleReverse,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Flip,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Reverse", style = MonoBadgeStyle) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalCoral,
                        selectedLabelColor = StudioObsidian,
                        selectedLeadingIconColor = StudioObsidian
                    ),
                    modifier = Modifier.testTag("${testTagPrefix}_reverse_toggle")
                )
                if (hasActiveFx) {
                    TextButton(
                        onClick = onResetFx,
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Reset FX",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("Reset", style = MonoBadgeStyle)
                    }
                }
            }
        }

        // --- Pitch Shift Section ---
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = PitchViolet,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("PITCH SHIFT", style = MonoBadgeStyle, color = PitchViolet)
                }
                val sign = if (pitchSemitones > 0.05f) "+" else ""
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(PitchViolet.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%s%.1f st", sign, pitchSemitones),
                        style = MonoTimecodeStyle,
                        color = PitchViolet
                    )
                }
            }

            Slider(
                value = pitchSemitones,
                onValueChange = { raw ->
                    // Snap cleanly to 0.5 semitone increments
                    val snapped = (raw * 2f).roundToInt() / 2f
                    onPitchChange(snapped.coerceIn(-12f, 12f))
                },
                valueRange = -12f..12f,
                colors = SliderDefaults.colors(
                    thumbColor = PitchViolet,
                    activeTrackColor = PitchViolet
                ),
                modifier = Modifier.testTag("${testTagPrefix}_pitch_slider")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PitchPresets.forEach { st ->
                    val selected = abs(pitchSemitones - st) < 0.2f
                    val label = if (st > 0f) "+${st.toInt()}" else "${st.toInt()}"
                    FilterChip(
                        selected = selected,
                        onClick = { onPitchChange(st) },
                        label = { Text(label, style = MonoBadgeStyle) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PitchViolet,
                            selectedLabelColor = StudioObsidian
                        )
                    )
                }
            }
        }

        // --- Studio Reverb Section ---
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = PhosphorMint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("STUDIO REVERB", style = MonoBadgeStyle, color = PhosphorMint)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(PhosphorMint.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (reverbMix <= 0.01f) "OFF" else "WET ${(reverbMix * 100).roundToInt()}%",
                        style = MonoTimecodeStyle,
                        color = PhosphorMint
                    )
                }
            }

            Slider(
                value = reverbMix,
                onValueChange = { onReverbMixChange(it.coerceIn(0f, 1f)) },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = PhosphorMint,
                    activeTrackColor = PhosphorMint
                ),
                modifier = Modifier.testTag("${testTagPrefix}_reverb_mix_slider")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ReverbPresets.forEach { (name, pair) ->
                    val (presetMix, presetSize) = pair
                    val selected = abs(reverbMix - presetMix) < 0.08f
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onReverbMixChange(presetMix)
                            onReverbRoomSizeChange(presetSize)
                        },
                        label = { Text(name, style = MonoBadgeStyle) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PhosphorMint,
                            selectedLabelColor = StudioObsidian
                        )
                    )
                }
            }

            if (reverbMix > 0.01f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "ROOM ${(reverbRoomSize * 100).roundToInt()}%",
                        style = MonoBadgeStyle,
                        color = StudioAmber
                    )
                    Slider(
                        value = reverbRoomSize,
                        onValueChange = { onReverbRoomSizeChange(it.coerceIn(0.15f, 0.95f)) },
                        valueRange = 0.15f..0.95f,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${testTagPrefix}_reverb_room_slider"),
                        colors = SliderDefaults.colors(
                            thumbColor = StudioAmber,
                            activeTrackColor = StudioAmber
                        )
                    )
                }
            }
        }
    }
}
