package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.PlaybackSource
import com.example.audio.SpeedMode
import com.example.data.SampleClipEntity
import com.example.ui.StudioUiState
import com.example.ui.components.InteractiveWaveformSlicer
import com.example.ui.components.StudioFxRack
import com.example.ui.components.formatDurationShort
import com.example.ui.components.formatTimecodePrecise
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.PitchViolet
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.samplePadColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val EditorSpeedPresets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val EditorZoomPresets = listOf(1f, 2f, 4f, 8f, 16f)

@Composable
fun SampleEditorScreen(
    sample: SampleClipEntity,
    uiState: StudioUiState,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onToggleLoop: () -> Unit,
    onTrimFractionsChange: (Float, Float) -> Unit,
    onNudgeTrimStart: (Long) -> Unit,
    onNudgeTrimEnd: (Long) -> Unit,
    onResetTrim: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onPinchZoom: (Float, Float) -> Unit,
    onPanChange: (Float) -> Unit,
    onUpdateSample: (SampleClipEntity) -> Unit,
    onAddToSequence: () -> Unit,
    onExportSample: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)

    val editor = uiState.sampleEditor
    val accent = samplePadColor(sample.accentColorIndex)
    val origDur = sample.originalDurationMs.coerceAtLeast(20L).toFloat()
    val startFrac = (sample.safeTrimStartMs / origDur).coerceIn(0f, 0.99f)
    val endFrac = (sample.safeTrimEndMs / origDur).coerceIn((startFrac + 0.01f).coerceAtMost(1f), 1f)
    val isTrimmed = sample.safeTrimStartMs > 0L || sample.safeTrimEndMs < sample.originalDurationMs

    val isPlaying = uiState.playback.isPlaying &&
        uiState.playback.source == PlaybackSource.SAMPLE &&
        uiState.playback.activeSampleId == sample.id

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 760.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Editor Top Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(StudioDeck)
                    .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("sample_editor_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Sample Bank",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SAMPLE EDITOR",
                        style = MonoBadgeStyle,
                        color = accent
                    )
                    Text(
                        text = sample.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isTrimmed) {
                    TextButton(
                        onClick = onResetTrim,
                        modifier = Modifier.testTag("sample_editor_reset_trim")
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Full Clip", style = MonoBadgeStyle)
                    }
                }
            }

            // Zoom Bar for Precision Sample Trimming (1x..16x)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(StudioDeck)
                    .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorZoomPresets.forEach { z ->
                        val selected = abs(editor.zoomLevel - z) < 0.25f
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) PhosphorMint else StudioPanel)
                                .clickable { onZoomChange(z) }
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                                .testTag("editor_zoom_${z.toInt()}x"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${z.toInt()}x",
                                style = MonoBadgeStyle,
                                color = if (selected) StudioObsidian else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onZoomChange((editor.zoomLevel / 1.5f).coerceAtLeast(1f)) },
                        enabled = editor.zoomLevel > 1.05f,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioPanel)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ZoomOut,
                            contentDescription = "Zoom out sample",
                            tint = if (editor.zoomLevel > 1.05f) PhosphorMint else MaterialTheme.colorScheme.outline
                        )
                    }
                    IconButton(
                        onClick = { onZoomChange((editor.zoomLevel * 1.5f).coerceAtMost(16f)) },
                        enabled = editor.zoomLevel < 15.9f,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioPanel)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ZoomIn,
                            contentDescription = "Zoom in sample",
                            tint = if (editor.zoomLevel < 15.9f) PhosphorMint else MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }

            // Interactive Sample Trim Waveform
            InteractiveWaveformSlicer(
                peaks = sample.waveformPeaks(),
                zoomedRegionPeaks = editor.zoomedRegionPeaks,
                startFraction = startFrac,
                endFraction = endFrac,
                viewStartFraction = editor.viewStartFraction,
                viewEndFraction = editor.viewEndFraction,
                playheadFractionInSelection = if (isPlaying) uiState.playback.progress else null,
                reversedVisual = sample.reverse,
                minGapFraction = (20f / origDur).coerceIn(0.005f, 0.2f),
                onSelectionChange = onTrimFractionsChange,
                onPinchZoom = onPinchZoom,
                testTagName = "sample_editor_waveform",
                height = 184.dp
            )

            // Pan bar + One-Tap 1x Reset when zoomed in
            if (editor.zoomLevel > 1.05f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(text = "SCROLL", style = MonoBadgeStyle, color = PhosphorMint)
                    Slider(
                        value = editor.panFraction,
                        onValueChange = onPanChange,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = PhosphorMint,
                            activeTrackColor = PhosphorMint
                        )
                    )
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StudioPanel)
                            .border(1.dp, PhosphorMint.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .clickable { onZoomChange(1f) }
                            .padding(horizontal = 12.dp)
                            .testTag("editor_zoom_reset_1x"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "1x", style = MonoBadgeStyle, color = PhosphorMint)
                    }
                }
            }

            // Precision Sample Shortening / Trim Nudge Cards (-50ms, -5ms, +5ms, +50ms)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PrecisionTimecodeNudgeCard(
                    label = "TRIM IN",
                    value = formatTimecodePrecise(sample.safeTrimStartMs),
                    accent = SignalCoral,
                    coarseStepMs = 50L,
                    fineStepMs = 5L,
                    onNudge = onNudgeTrimStart,
                    modifier = Modifier.weight(1f)
                )
                PrecisionTimecodeNudgeCard(
                    label = "TRIM OUT",
                    value = formatTimecodePrecise(sample.safeTrimEndMs),
                    accent = PhosphorMint,
                    coarseStepMs = 50L,
                    fineStepMs = 5L,
                    onNudge = onNudgeTrimEnd,
                    modifier = Modifier.weight(1f)
                )
            }

            // Audition + Loop + Sequence + Export Action Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onTogglePlay,
                    enabled = !uiState.isPreparingPlayback || isPlaying,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isPlaying) StudioAmber else PhosphorMint,
                        contentColor = StudioObsidian
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("sample_editor_play_button")
                ) {
                    if (uiState.isPreparingPlayback && !isPlaying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = StudioObsidian,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = "Rendering FX…", fontWeight = FontWeight.Bold, maxLines = 1)
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isPlaying) "Stop" else "Audition (${formatDurationShort(sample.effectiveDurationMs)})",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                IconButton(
                    onClick = onToggleLoop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (editor.loopPreview) PhosphorMint.copy(alpha = 0.16f) else StudioPanel)
                        .border(
                            1.dp,
                            if (editor.loopPreview) PhosphorMint else StudioBorder,
                            RoundedCornerShape(14.dp)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Repeat,
                        contentDescription = stringResource(R.string.cd_loop),
                        tint = if (editor.loopPreview) PhosphorMint else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FilledTonalButton(
                    onClick = onExportSample,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = SignalCoral.copy(alpha = 0.18f),
                        contentColor = SignalCoral
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("sample_editor_export_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export")
                }
            }

            // Speed & Time Mode Panel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(StudioDeck)
                    .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SAMPLE SPEED", style = MonoBadgeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${String.format(Locale.US, "%.2fx", sample.speed)} · TRIM ${
                            formatDurationShort(sample.trimmedDurationMs)
                        } → ${formatDurationShort(sample.effectiveDurationMs)}",
                        style = MonoTimecodeStyle,
                        color = StudioAmber
                    )
                }

                Slider(
                    value = sample.speed,
                    onValueChange = { raw ->
                        val snapped = (raw * 20f).roundToInt() / 20f
                        onUpdateSample(sample.copy(speed = snapped))
                    },
                    valueRange = 0.25f..3.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = StudioAmber,
                        activeTrackColor = StudioAmber
                    ),
                    modifier = Modifier.testTag("sample_editor_speed_slider")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EditorSpeedPresets.forEach { preset ->
                        val selected = abs(sample.speed - preset) < 0.02f
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateSample(sample.copy(speed = preset)) },
                            label = { Text("${preset}x", style = MonoBadgeStyle) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StudioAmber,
                                selectedLabelColor = StudioObsidian
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpeedModeButton(
                        label = "Tape Varispeed",
                        subtitle = "Classic pitch shift",
                        selected = sample.resolvedSpeedMode == SpeedMode.TAPE_VARISPEED,
                        accent = SignalCoral,
                        onClick = { onUpdateSample(sample.copy(speedMode = SpeedMode.TAPE_VARISPEED.storageKey)) },
                        modifier = Modifier.weight(1f)
                    )
                    SpeedModeButton(
                        label = "Pitch Lock",
                        subtitle = "Keep original pitch",
                        selected = sample.resolvedSpeedMode == SpeedMode.PITCH_LOCK,
                        accent = PitchViolet,
                        onClick = { onUpdateSample(sample.copy(speedMode = SpeedMode.PITCH_LOCK.storageKey)) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Pitch, Reverb & Reverse FX Rack
            StudioFxRack(
                pitchSemitones = sample.pitchSemitones,
                reverbMix = sample.reverbMix,
                reverbRoomSize = sample.reverbRoomSize,
                reverse = sample.reverse,
                onPitchChange = { onUpdateSample(sample.copy(pitchSemitones = it)) },
                onReverbMixChange = { onUpdateSample(sample.copy(reverbMix = it)) },
                onReverbRoomSizeChange = { onUpdateSample(sample.copy(reverbRoomSize = it)) },
                onToggleReverse = { onUpdateSample(sample.copy(reverse = !sample.reverse)) },
                onResetFx = {
                    onUpdateSample(
                        sample.copy(
                            pitchSemitones = 0f,
                            reverbMix = 0f,
                            reverbRoomSize = 0.55f,
                            reverse = false
                        )
                    )
                },
                testTagPrefix = "editor"
            )

            // Gain & Fades Polishing Panel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(StudioDeck)
                    .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "GAIN ${(sample.gain * 100).roundToInt()}%",
                        style = MonoBadgeStyle,
                        color = PhosphorMint
                    )
                    Slider(
                        value = sample.gain,
                        onValueChange = { onUpdateSample(sample.copy(gain = it)) },
                        valueRange = 0.2f..1.6f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = PhosphorMint,
                            activeTrackColor = PhosphorMint
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FADE IN ${sample.fadeInMs}ms",
                            style = MonoBadgeStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = sample.fadeInMs.toFloat(),
                            onValueChange = { onUpdateSample(sample.copy(fadeInMs = it.roundToInt())) },
                            valueRange = 0f..150f,
                            colors = SliderDefaults.colors(
                                thumbColor = SignalCoral,
                                activeTrackColor = SignalCoral
                            )
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FADE OUT ${sample.fadeOutMs}ms",
                            style = MonoBadgeStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = sample.fadeOutMs.toFloat(),
                            onValueChange = { onUpdateSample(sample.copy(fadeOutMs = it.roundToInt())) },
                            valueRange = 0f..250f,
                            colors = SliderDefaults.colors(
                                thumbColor = SignalCoral,
                                activeTrackColor = SignalCoral
                            )
                        )
                    }
                }
            }

            // Bottom Quick Add to Sequence CTA
            FilledTonalButton(
                onClick = onAddToSequence,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = PhosphorMint.copy(alpha = 0.16f),
                    contentColor = PhosphorMint
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("sample_editor_add_sequence_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Add Edited Sample to Sequence", fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
