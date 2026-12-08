package com.example.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.PlaybackSource
import com.example.audio.SpeedMode
import com.example.data.AudioTrackEntity
import com.example.ui.StudioUiState
import com.example.ui.components.InteractiveWaveformSlicer
import com.example.ui.components.StudioFxRack
import com.example.ui.components.formatDurationShort
import com.example.ui.components.formatTimecode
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val SpeedPresets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val ZoomPresetLevels = listOf(1f, 2f, 4f, 8f, 16f, 32f)

@Composable
fun SlicerScreen(
    uiState: StudioUiState,
    onImportAudio: () -> Unit,
    onLoadDemoBeat: () -> Unit,
    onSelectTrack: (Long) -> Unit,
    onDeleteTrack: (AudioTrackEntity) -> Unit,
    onSelectionChange: (Float, Float) -> Unit,
    onNudgeStart: (Long) -> Unit,
    onNudgeEnd: (Long) -> Unit,
    onZoomChange: (Float) -> Unit,
    onPinchZoom: (Float, Float) -> Unit,
    onZoomToSelection: () -> Unit,
    onPanChange: (Float) -> Unit,
    onPreviewSpeedChange: (Float) -> Unit,
    onPreviewSpeedModeChange: (SpeedMode) -> Unit,
    onPreviewPitchChange: (Float) -> Unit,
    onPreviewReverbMixChange: (Float) -> Unit,
    onPreviewReverbRoomChange: (Float) -> Unit,
    onTogglePreviewReverse: () -> Unit,
    onResetSlicerFx: () -> Unit,
    onToggleLoopPreview: () -> Unit,
    onTogglePlayback: () -> Unit,
    onCutSample: () -> Unit,
    onAutoChop: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTrack = uiState.activeTrack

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
            if (uiState.isImporting) {
                ImportingProgressDeck()
            }

            if (activeTrack == null) {
                EmptyStudioWelcomeDeck(
                    onImportAudio = onImportAudio,
                    onLoadDemoBeat = onLoadDemoBeat
                )
            } else {
                // Loaded Track Selector Strip
                TrackDeckSelectorRow(
                    tracks = uiState.tracks,
                    activeTrackId = activeTrack.id,
                    onSelectTrack = onSelectTrack,
                    onDeleteTrack = onDeleteTrack,
                    onImportAudio = onImportAudio
                )

                // Active Track Info + Interactive Zoom Controls (1x..32x, +/- & Fit Selection)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(StudioDeck)
                        .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTrack.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeTrack.sourceFormat} · ${activeTrack.sampleRate / 1000.0}kHz · ${
                                    if (activeTrack.channels == 1) "MONO" else "STEREO"
                                } · ${formatTimecode(activeTrack.durationMs)}",
                                style = MonoBadgeStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Zoom Out / Readout / Zoom In / Fit Cut
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = { onZoomChange((uiState.slicer.zoomLevel / 1.6f).coerceAtLeast(1f)) },
                                enabled = uiState.slicer.zoomLevel > 1.05f,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StudioPanel)
                                    .testTag("slicer_zoom_out_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ZoomOut,
                                    contentDescription = "Zoom out waveform",
                                    tint = if (uiState.slicer.zoomLevel > 1.05f) PhosphorMint else MaterialTheme.colorScheme.outline
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioObsidian)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.1fx", uiState.slicer.zoomLevel),
                                    style = MonoBadgeStyle,
                                    color = PhosphorMint
                                )
                            }

                            IconButton(
                                onClick = { onZoomChange((uiState.slicer.zoomLevel * 1.6f).coerceAtMost(32f)) },
                                enabled = uiState.slicer.zoomLevel < 31.9f,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StudioPanel)
                                    .testTag("slicer_zoom_in_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ZoomIn,
                                    contentDescription = "Zoom in waveform",
                                    tint = if (uiState.slicer.zoomLevel < 31.9f) PhosphorMint else MaterialTheme.colorScheme.outline
                                )
                            }

                            IconButton(
                                onClick = onZoomToSelection,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SignalCoral.copy(alpha = 0.16f))
                                    .testTag("slicer_zoom_fit_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CenterFocusStrong,
                                    contentDescription = "Zoom to selection",
                                    tint = SignalCoral
                                )
                            }
                        }
                    }

                    // Quick Zoom Preset Chips (1x, 2x, 4x, 8x, 16x, 32x)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ZoomPresetLevels.forEach { z ->
                            val selected = abs(uiState.slicer.zoomLevel - z) < 0.25f
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) PhosphorMint else StudioPanel)
                                    .clickable { onZoomChange(z) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("zoom_${z.toInt()}x"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${z.toInt()}x",
                                    style = MonoBadgeStyle,
                                    color = if (selected) StudioObsidian else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Pinch to zoom",
                            style = MonoBadgeStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Interactive Waveform Slicer Oscilloscope (supports 2-finger pinch zoom & high-res region peaks)
                val isSlicerPlaying = uiState.playback.isPlaying && uiState.playback.source == PlaybackSource.SLICER
                InteractiveWaveformSlicer(
                    peaks = activeTrack.waveformPeaks(),
                    zoomedRegionPeaks = uiState.slicer.zoomedRegionPeaks,
                    startFraction = uiState.slicer.startFraction,
                    endFraction = uiState.slicer.endFraction,
                    viewStartFraction = uiState.slicer.viewStartFraction,
                    viewEndFraction = uiState.slicer.viewEndFraction,
                    playheadFractionInSelection = if (isSlicerPlaying) uiState.playback.progress else null,
                    reversedVisual = uiState.slicer.previewReverse,
                    onSelectionChange = onSelectionChange,
                    onPinchZoom = onPinchZoom
                )

                // Zoom Pan Bar + One-Tap 1x Reset (visible when zoomed > 1x)
                if (uiState.slicer.zoomLevel > 1.05f) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "SCROLL",
                            style = MonoBadgeStyle,
                            color = PhosphorMint
                        )
                        Slider(
                            value = uiState.slicer.panFraction,
                            onValueChange = onPanChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("slicer_pan_slider"),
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
                                .testTag("slicer_zoom_reset_1x"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "1x",
                                style = MonoBadgeStyle,
                                color = PhosphorMint
                            )
                        }
                    }
                }

                // Precision Millisecond IN / OUT Timecode Deck + Fine Nudge (-100ms, -10ms, +10ms, +100ms)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrecisionTimecodeNudgeCard(
                        label = stringResource(R.string.label_in_point),
                        value = formatTimecodePrecise(uiState.selectionStartMs),
                        accent = SignalCoral,
                        coarseStepMs = 100L,
                        fineStepMs = 10L,
                        onNudge = onNudgeStart,
                        modifier = Modifier.weight(1f)
                    )
                    PrecisionTimecodeNudgeCard(
                        label = stringResource(R.string.label_out_point),
                        value = formatTimecodePrecise(uiState.selectionEndMs),
                        accent = PhosphorMint,
                        coarseStepMs = 100L,
                        fineStepMs = 10L,
                        onNudge = onNudgeEnd,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Main Hardware Transport & Cut Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onTogglePlayback,
                        enabled = !uiState.isPreparingPlayback || isSlicerPlaying,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (isSlicerPlaying) StudioAmber else StudioPanel,
                            contentColor = if (isSlicerPlaying) StudioObsidian else PhosphorMint
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("slicer_play_button")
                    ) {
                        if (uiState.isPreparingPlayback && !isSlicerPlaying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = PhosphorMint,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Rendering…")
                        } else {
                            Icon(
                                imageVector = if (isSlicerPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isSlicerPlaying) "Stop" else "Audition")
                        }
                    }

                    IconButton(
                        onClick = onToggleLoopPreview,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (uiState.slicer.loopPreview) PhosphorMint.copy(alpha = 0.16f) else StudioPanel
                            )
                            .border(
                                1.dp,
                                if (uiState.slicer.loopPreview) PhosphorMint else StudioBorder,
                                RoundedCornerShape(14.dp)
                            )
                            .testTag("slicer_loop_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = stringResource(R.string.cd_loop),
                            tint = if (uiState.slicer.loopPreview) PhosphorMint else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = onCutSample,
                        enabled = !uiState.isCutting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalCoral,
                            contentColor = StudioObsidian
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("cut_sample_button")
                    ) {
                        if (uiState.isCutting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = StudioObsidian,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Rounded.ContentCut, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_cut_sample),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Speed & Mode Preview Panel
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "TRACK SPEED",
                                style = MonoBadgeStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioAmber.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.2fx", uiState.slicer.previewSpeed),
                                    style = MonoTimecodeStyle,
                                    color = StudioAmber
                                )
                            }
                        }

                        val effectiveMs = (uiState.selectionDurationMs / uiState.slicer.previewSpeed).roundToInt().toLong()
                        Text(
                            text = "OUT LEN ${formatDurationShort(effectiveMs)}",
                            style = MonoBadgeStyle,
                            color = PhosphorMint
                        )
                    }

                    Slider(
                        value = uiState.slicer.previewSpeed,
                        onValueChange = { raw ->
                            val snapped = (raw * 20f).roundToInt() / 20f
                            onPreviewSpeedChange(snapped)
                        },
                        valueRange = 0.25f..3.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = StudioAmber,
                            activeTrackColor = StudioAmber
                        ),
                        modifier = Modifier.testTag("slicer_speed_slider")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SpeedPresets.forEach { preset ->
                            val isSelected = abs(uiState.slicer.previewSpeed - preset) < 0.02f
                            FilterChip(
                                selected = isSelected,
                                onClick = { onPreviewSpeedChange(preset) },
                                label = {
                                    Text(
                                        text = "${preset}x",
                                        style = MonoBadgeStyle
                                    )
                                },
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
                            label = stringResource(R.string.mode_tape),
                            subtitle = "Pitch shifts with speed",
                            selected = uiState.slicer.previewSpeedMode == SpeedMode.TAPE_VARISPEED,
                            accent = SignalCoral,
                            onClick = { onPreviewSpeedModeChange(SpeedMode.TAPE_VARISPEED) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("slicer_mode_tape")
                        )
                        SpeedModeButton(
                            label = stringResource(R.string.mode_pitch_lock),
                            subtitle = "Preserves musical pitch",
                            selected = uiState.slicer.previewSpeedMode == SpeedMode.PITCH_LOCK,
                            accent = PitchViolet,
                            onClick = { onPreviewSpeedModeChange(SpeedMode.PITCH_LOCK) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("slicer_mode_pitch_lock")
                        )
                    }
                }

                // Track-Level Pitch, Reverb & Reverse FX Rack (previewed live & carried into cut samples!)
                StudioFxRack(
                    pitchSemitones = uiState.slicer.previewPitchSemitones,
                    reverbMix = uiState.slicer.previewReverbMix,
                    reverbRoomSize = uiState.slicer.previewReverbRoomSize,
                    reverse = uiState.slicer.previewReverse,
                    onPitchChange = onPreviewPitchChange,
                    onReverbMixChange = onPreviewReverbMixChange,
                    onReverbRoomSizeChange = onPreviewReverbRoomChange,
                    onToggleReverse = onTogglePreviewReverse,
                    onResetFx = onResetSlicerFx,
                    testTagPrefix = "slicer"
                )

                // Auto-Chop Rhythm Slicer Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onAutoChop(4) },
                        enabled = !uiState.isCutting,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("auto_chop_4_button")
                    ) {
                        Icon(Icons.Rounded.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Chop 4 Slices")
                    }
                    OutlinedButton(
                        onClick = { onAutoChop(8) },
                        enabled = !uiState.isCutting,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("auto_chop_8_button")
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Chop 8 Slices")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EmptyStudioWelcomeDeck(
    onImportAudio: () -> Unit,
    onLoadDemoBeat: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(StudioDeck)
            .border(1.dp, StudioBorder, RoundedCornerShape(22.dp)),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_studio_hero_1796681286486),
                contentDescription = stringResource(R.string.cd_studio_hero),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, StudioDeck.copy(alpha = 0.6f), StudioDeck)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(StudioObsidian.copy(alpha = 0.82f))
                    .border(1.dp, PhosphorMint.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = stringResource(R.string.label_supported_formats),
                    style = MonoBadgeStyle,
                    color = PhosphorMint
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.empty_slicer_title),
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = stringResource(R.string.empty_slicer_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onImportAudio,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SignalCoral,
                    contentColor = StudioObsidian
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("import_audio_button")
            ) {
                Icon(Icons.Rounded.FileOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Import Audio (MP3, MP4, WAV, FLAC)",
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = onLoadDemoBeat,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("load_demo_button")
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = PhosphorMint)
                Spacer(Modifier.width(8.dp))
                Text("Load Built-In 120 BPM Demo Beat", color = PhosphorMint)
            }
        }
    }
}

@Composable
private fun ImportingProgressDeck() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PhosphorMint.copy(alpha = 0.12f))
            .border(1.dp, PhosphorMint, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            color = PhosphorMint,
            strokeWidth = 2.5.dp
        )
        Column {
            Text("Decoding Studio Audio…", style = MaterialTheme.typography.titleSmall, color = PhosphorMint)
            Text(
                "Extracting sample-accurate PCM waveform peaks",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TrackDeckSelectorRow(
    tracks: List<AudioTrackEntity>,
    activeTrackId: Long,
    onSelectTrack: (Long) -> Unit,
    onDeleteTrack: (AudioTrackEntity) -> Unit,
    onImportAudio: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = onImportAudio,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = SignalCoral.copy(alpha = 0.18f),
                contentColor = SignalCoral
            ),
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier
                .height(48.dp)
                .testTag("import_another_track_button")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.cd_import), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Import")
        }

        tracks.forEach { track ->
            val selected = track.id == activeTrackId
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) StudioPanel else StudioDeck)
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) PhosphorMint else StudioBorder,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelectTrack(track.id) }
                    .padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (selected) PhosphorMint else StudioObsidian)
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = track.sourceFormat,
                        style = MonoBadgeStyle,
                        color = if (selected) StudioObsidian else PhosphorMint
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp)
                )
                IconButton(
                    onClick = { onDeleteTrack(track) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove ${track.title}",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun PrecisionTimecodeNudgeCard(
    label: String,
    value: String,
    accent: Color,
    coarseStepMs: Long,
    fineStepMs: Long,
    onNudge: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(StudioDeck)
            .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MonoBadgeStyle, color = accent)
            Text(text = value, style = MonoTimecodeStyle, color = MaterialTheme.colorScheme.onSurface)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(-coarseStepMs, -fineStepMs, fineStepMs, coarseStepMs).forEach { delta ->
                val text = if (delta > 0) "+${delta}" else "$delta"
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioPanel)
                        .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
                        .clickable { onNudge(delta) }
                        .testTag("nudge_${label.lowercase().replace(" ", "_")}_$delta"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = text,
                        style = MonoBadgeStyle,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
fun SpeedModeButton(
    label: String,
    subtitle: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else StudioPanel)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent else StudioBorder,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
