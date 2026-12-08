package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DrumPadSlotEntity
import com.example.data.SampleClipEntity
import com.example.ui.StudioUiState
import com.example.ui.components.MiniWaveformPreview
import com.example.ui.components.formatDurationShort
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.PitchViolet
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioPanelHigh
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.samplePadColor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrumPadScreen(
    uiState: StudioUiState,
    onTriggerPad: (Int) -> Unit,
    onOpenPadConfig: (Int) -> Unit,
    onDismissPadConfig: () -> Unit,
    onAssignSampleToPad: (padIndex: Int, sampleId: Long) -> Unit,
    onUpdatePadSlot: (DrumPadSlotEntity) -> Unit,
    onClearPad: (Int) -> Unit,
    onClearAllPads: () -> Unit,
    onImportAudioToPad: (Int) -> Unit,
    onLoadStudio808Kit: () -> Unit,
    onAutoFillFromBank: () -> Unit,
    onStopAllVoices: () -> Unit,
    onMasterVolumeChange: (Float) -> Unit,
    onToggleRecordToSequence: () -> Unit,
    onOpenSampleEditor: (Long) -> Unit,
    onGoToSlicer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val drumDeck = uiState.drumDeck
    val samplesById = uiState.samplesById
    val loadedCount = uiState.loadedDrumPadCount
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hardware Drum Machine Header & Master Strip
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            shape = RoundedCornerShape(16.dp),
            color = StudioDeck,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "9-PAD DRUM MACHINE",
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioPanelHigh)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "$loadedCount / 9",
                                    style = MonoBadgeStyle,
                                    color = if (loadedCount > 0) PhosphorMint else StudioTextMuted
                                )
                            }
                        }
                        Text(
                            text = if (drumDeck.recordToSequence) {
                                "Recording live hits into Sequencer (${uiState.sequenceSteps.size} steps)"
                            } else {
                                "Tap pads to trigger · Tap gear on any pad to load or tune"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (drumDeck.recordToSequence) SignalCrimson else StudioTextSecondary
                        )
                    }
                }

                // Master Output + REC SEQ + Panic Stop Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (drumDeck.masterVolume <= 0.02f) {
                            Icons.Rounded.VolumeOff
                        } else {
                            Icons.Rounded.VolumeUp
                        },
                        contentDescription = null,
                        tint = StudioAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Slider(
                        value = drumDeck.masterVolume,
                        onValueChange = onMasterVolumeChange,
                        valueRange = 0f..1.4f,
                        colors = SliderDefaults.colors(
                            thumbColor = StudioAmber,
                            activeTrackColor = StudioAmber,
                            inactiveTrackColor = StudioPanelHigh
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("drum_master_volume_slider")
                    )
                    Text(
                        text = "${(drumDeck.masterVolume * 100f).roundToInt()}%",
                        style = MonoBadgeStyle,
                        color = StudioAmber,
                        modifier = Modifier.width(38.dp)
                    )

                    FilterChip(
                        selected = drumDeck.recordToSequence,
                        onClick = onToggleRecordToSequence,
                        label = {
                            Text(
                                text = stringResource(R.string.action_rec_seq),
                                style = MonoBadgeStyle
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = if (drumDeck.recordToSequence) StudioObsidian else SignalCrimson
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SignalCrimson,
                            selectedLabelColor = StudioObsidian,
                            containerColor = StudioPanel,
                            labelColor = StudioTextSecondary
                        ),
                        modifier = Modifier.testTag("drum_rec_seq_toggle")
                    )

                    Surface(
                        onClick = onStopAllVoices,
                        shape = RoundedCornerShape(10.dp),
                        color = StudioPanelHigh,
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("drum_stop_all_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.cd_stop_all_pads),
                                tint = SignalCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // Quick Kit Action Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onLoadStudio808Kit,
                enabled = !drumDeck.isLoadingKit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SignalCoral,
                    contentColor = StudioObsidian
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1.2f)
                    .testTag("load_808_kit_button")
            ) {
                if (drumDeck.isLoadingKit) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = StudioObsidian
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_load_808_kit),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }

            OutlinedButton(
                onClick = onAutoFillFromBank,
                enabled = uiState.samples.isNotEmpty() && !drumDeck.isLoadingKit,
                border = BorderStroke(1.dp, PhosphorMint.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = PhosphorMint),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("autofill_pads_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.LibraryMusic,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.action_autofill_pads),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }

            OutlinedButton(
                onClick = onClearAllPads,
                enabled = loadedCount > 0,
                border = BorderStroke(1.dp, StudioBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioTextSecondary),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("clear_pads_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.action_clear_pads),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
        }

        // Tactile 3x3 Hardware Drum Pad Matrix (P1..P9)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp),
            shape = RoundedCornerShape(20.dp),
            color = StudioDeck,
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (row in 0 until 3) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (col in 0 until 3) {
                            val padIndex = row * 3 + col
                            val slot = uiState.padSlot(padIndex)
                            val sample = slot.sampleId?.let { samplesById[it] }
                            val hitCount = drumDeck.padHitCounters[padIndex] ?: 0
                            val isLoading = padIndex in drumDeck.loadingPadIndices
                            val isReady = padIndex in drumDeck.loadedPadIndices

                            TactileDrumPad(
                                padIndex = padIndex,
                                slot = slot,
                                sample = sample,
                                hitCount = hitCount,
                                isLoading = isLoading,
                                isReady = isReady,
                                onTrigger = { onTriggerPad(padIndex) },
                                onConfigure = { onOpenPadConfig(padIndex) },
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                            )
                        }
                    }
                }
            }
        }

        // Subtle Hardware Performance Tip Footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "POLYPHONIC · MULTI-TOUCH · CHOKE GROUPS",
                style = MonoBadgeStyle,
                color = StudioTextMuted
            )
            Text(
                text = "44.1 kHz STEREO",
                style = MonoBadgeStyle,
                color = StudioTextMuted
            )
        }
    }

    // Pad Sample Loader & Mixer Bottom Sheet
    val configuringIndex = drumDeck.configuringPadIndex
    if (configuringIndex != null) {
        val slot = uiState.padSlot(configuringIndex)
        val assignedSample = slot.sampleId?.let { samplesById[it] }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = onDismissPadConfig,
            sheetState = sheetState,
            containerColor = StudioDeck,
            contentColor = StudioTextPrimary
        ) {
            PadConfigurationSheetContent(
                padIndex = configuringIndex,
                slot = slot,
                assignedSample = assignedSample,
                allSamples = uiState.samples,
                onTriggerPreview = { onTriggerPad(configuringIndex) },
                onImportAudioFile = { onImportAudioToPad(configuringIndex) },
                onAssignSample = { sampleId -> onAssignSampleToPad(configuringIndex, sampleId) },
                onUpdateSlot = onUpdatePadSlot,
                onClearPad = { onClearPad(configuringIndex) },
                onEditSampleFx = { sampleId ->
                    onDismissPadConfig()
                    onOpenSampleEditor(sampleId)
                },
                onLoad808Kit = {
                    onDismissPadConfig()
                    onLoadStudio808Kit()
                },
                onGoToSlicer = {
                    onDismissPadConfig()
                    onGoToSlicer()
                },
                onClose = onDismissPadConfig
            )
        }
    }
}

@Composable
private fun TactileDrumPad(
    padIndex: Int,
    slot: DrumPadSlotEntity,
    sample: SampleClipEntity?,
    hitCount: Int,
    isLoading: Boolean,
    isReady: Boolean,
    onTrigger: () -> Unit,
    onConfigure: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val currentTrigger by rememberUpdatedState(onTrigger)
    val flashAnim = remember { Animatable(0f) }

    LaunchedEffect(hitCount) {
        if (hitCount > 0) {
            flashAnim.snapTo(1f)
            flashAnim.animateTo(0f, animationSpec = tween(durationMillis = 190))
        }
    }

    val flash = flashAnim.value
    val isLoaded = sample != null
    val accentColor = if (sample != null) {
        samplePadColor(sample.accentColorIndex)
    } else {
        StudioBorder
    }
    val effectiveAccent = if (slot.muted) StudioTextMuted else accentColor
    val shape = RoundedCornerShape(16.dp)
    val padLabel = "P${padIndex + 1}"
    val accessibilityDesc = if (sample != null) {
        "Drum pad $padLabel, ${sample.name}${if (slot.muted) ", muted" else ""}"
    } else {
        "Empty drum pad $padLabel, tap to load sample"
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                val pressScale = 1f - (0.045f * flash)
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .background(
                if (isLoaded) {
                    Brush.verticalGradient(
                        colors = listOf(
                            StudioPanelHigh.copy(alpha = 0.95f),
                            StudioPanel
                        )
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(StudioPanel.copy(alpha = 0.7f), StudioObsidian)
                    )
                }
            )
            .border(
                width = if (flash > 0.08f) 2.dp else 1.25.dp,
                color = when {
                    flash > 0.08f -> effectiveAccent
                    isLoaded -> effectiveAccent.copy(alpha = if (slot.muted) 0.25f else 0.58f)
                    else -> StudioBorder
                },
                shape = shape
            )
    ) {
        // Illuminated velocity hit glow overlay
        if (flash > 0.01f && isLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                effectiveAccent.copy(alpha = 0.42f * flash),
                                effectiveAccent.copy(alpha = 0.10f * flash),
                                Color.Transparent
                            )
                        )
                    )
            )
        }

        // Full-pad instant touch-down trigger surface (supports multi-touch drumming)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = accessibilityDesc
                    role = Role.Button
                }
                .pointerInput(padIndex) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        down.consume()
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentTrigger()
                    }
                }
                .testTag("drum_pad_$padIndex")
                .padding(10.dp)
        ) {
            // Top-left LED + Pad Index + Choke Group badge
            Row(
                modifier = Modifier.align(Alignment.TopStart),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                !isLoaded -> StudioTextMuted.copy(alpha = 0.4f)
                                slot.muted -> SignalCrimson
                                isLoading -> StudioAmber
                                flash > 0.1f -> Color.White
                                isReady -> effectiveAccent
                                else -> effectiveAccent.copy(alpha = 0.6f)
                            }
                        )
                )
                Text(
                    text = padLabel,
                    style = MonoBadgeStyle,
                    color = if (isLoaded) StudioTextSecondary else StudioTextMuted
                )
                if (isLoaded && slot.chokeGroup > 0) {
                    val chokeText = if (slot.chokeGroup == 1) "A" else "B"
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(PitchViolet.copy(alpha = 0.22f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "CH $chokeText",
                            style = MonoBadgeStyle,
                            color = PitchViolet
                        )
                    }
                }
            }

            // Center visual: Waveform preview for loaded sample, or "+ Load" prompt when empty
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = StudioAmber
                    )
                } else if (sample != null) {
                    MiniWaveformPreview(
                        peaks = sample.trimmedWaveformPeaks(),
                        accentColor = effectiveAccent,
                        reversed = sample.reverse,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = StudioTextMuted,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "LOAD",
                            style = MonoBadgeStyle,
                            color = StudioTextMuted
                        )
                    }
                }
            }

            // Bottom: Sample name + duration / mute status
            if (sample != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = sample.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (slot.muted) StudioTextMuted else StudioTextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (slot.muted) "MUTED" else formatDurationShort(sample.effectiveDurationMs),
                            style = MonoBadgeStyle,
                            color = if (slot.muted) SignalCrimson else StudioTextSecondary
                        )
                        if (slot.volume != 1.0f && !slot.muted) {
                            Text(
                                text = "${(slot.volume * 100f).roundToInt()}%",
                                style = MonoBadgeStyle,
                                color = StudioTextMuted
                            )
                        }
                    }
                }
            }
        }

        // Top-right Pad Configure / Sample Picker Button (layered above trigger box so it consumes taps cleanly)
        IconButton(
            onClick = onConfigure,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .testTag("pad_config_$padIndex")
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "${stringResource(R.string.cd_pad_settings)} $padLabel",
                tint = if (isLoaded) StudioTextSecondary else StudioTextMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun PadConfigurationSheetContent(
    padIndex: Int,
    slot: DrumPadSlotEntity,
    assignedSample: SampleClipEntity?,
    allSamples: List<SampleClipEntity>,
    onTriggerPreview: () -> Unit,
    onImportAudioFile: () -> Unit,
    onAssignSample: (Long) -> Unit,
    onUpdateSlot: (DrumPadSlotEntity) -> Unit,
    onClearPad: () -> Unit,
    onEditSampleFx: (Long) -> Unit,
    onLoad808Kit: () -> Unit,
    onGoToSlicer: () -> Unit,
    onClose: () -> Unit
) {
    val padLabel = "Pad P${padIndex + 1}"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Sheet Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "$padLabel Setup",
                    style = MaterialTheme.typography.titleLarge,
                    color = StudioTextPrimary
                )
                Text(
                    text = assignedSample?.let {
                        "Loaded: ${it.name} (${formatDurationShort(it.effectiveDurationMs)})"
                    } ?: "Empty slot — pick a cut sample or import audio",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (assignedSample != null) {
                    IconButton(
                        onClick = onTriggerPreview,
                        modifier = Modifier.testTag("pad_sheet_preview_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.action_preview),
                            tint = PhosphorMint
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = StudioTextSecondary
                    )
                }
            }
        }

        // Direct Import Audio File onto this Pad
        Button(
            onClick = onImportAudioFile,
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalCoral,
                contentColor = StudioObsidian
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pad_import_audio_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.FileOpen,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_import_to_pad),
                style = MaterialTheme.typography.labelLarge
            )
        }

        // Per-Pad Mixer & Choke Group Controls (when a sample is assigned)
        if (assignedSample != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioPanel,
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Pad Volume Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "GAIN",
                            style = MonoBadgeStyle,
                            color = StudioTextSecondary
                        )
                        Slider(
                            value = slot.volume,
                            onValueChange = { onUpdateSlot(slot.copy(volume = it)) },
                            valueRange = 0f..1.5f,
                            colors = SliderDefaults.colors(
                                thumbColor = PhosphorMint,
                                activeTrackColor = PhosphorMint,
                                inactiveTrackColor = StudioPanelHigh
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pad_volume_slider")
                        )
                        Text(
                            text = "${(slot.volume * 100f).roundToInt()}%",
                            style = MonoBadgeStyle,
                            color = PhosphorMint,
                            modifier = Modifier.width(42.dp)
                        )
                    }

                    // Choke Group Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "CHOKE",
                            style = MonoBadgeStyle,
                            color = StudioTextSecondary
                        )
                        Spacer(Modifier.width(2.dp))
                        listOf(0 to "Off", 1 to "Group A", 2 to "Group B").forEach { (groupId, label) ->
                            FilterChip(
                                selected = slot.chokeGroup == groupId,
                                onClick = { onUpdateSlot(slot.copy(chokeGroup = groupId)) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = PitchViolet,
                                    selectedLabelColor = StudioObsidian,
                                    containerColor = StudioPanelHigh,
                                    labelColor = StudioTextSecondary
                                ),
                                modifier = Modifier.testTag("pad_choke_$groupId")
                            )
                        }
                    }

                    // Mute / Edit FX / Clear Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = slot.muted,
                            onClick = { onUpdateSlot(slot.copy(muted = !slot.muted)) },
                            label = { Text(if (slot.muted) "Muted" else "Mute") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.VolumeOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SignalCrimson,
                                selectedLabelColor = StudioObsidian
                            ),
                            modifier = Modifier.testTag("pad_mute_toggle")
                        )
                        OutlinedButton(
                            onClick = { onEditSampleFx(assignedSample.id) },
                            border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioAmber),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pad_edit_sample_button")
                        ) {
                            Text("Edit FX & Trim", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onClearPad,
                            border = BorderStroke(1.dp, StudioBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SignalCrimson),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("pad_clear_single_button")
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = StudioBorder)

        // Sample Bank Picker
        Text(
            text = "LOAD FROM SAMPLE BANK (${allSamples.size})",
            style = MonoBadgeStyle,
            color = StudioTextSecondary
        )

        if (allSamples.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StudioPanel,
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No cut samples in your Sample Bank yet. Cut chops in Slicer or load the built-in 808 Studio Kit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onLoad808Kit, modifier = Modifier.weight(1f)) {
                            Text("Load 808 Kit")
                        }
                        OutlinedButton(onClick = onGoToSlicer, modifier = Modifier.weight(1f)) {
                            Text("Go to Slicer")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(allSamples, key = { it.id }) { sample ->
                    val isSelected = slot.sampleId == sample.id
                    val accent = samplePadColor(sample.accentColorIndex)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) StudioPanelHigh else StudioPanel,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) PhosphorMint else StudioBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAssignSample(sample.id) }
                            .testTag("assign_sample_${sample.id}_to_pad")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(accent)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = sample.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StudioTextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatDurationShort(sample.effectiveDurationMs)} · ${String.format(java.util.Locale.US, "%.2fx", sample.speed)}",
                                    style = MonoBadgeStyle,
                                    color = StudioTextSecondary
                                )
                            }
                            MiniWaveformPreview(
                                peaks = sample.trimmedWaveformPeaks(),
                                accentColor = accent,
                                reversed = sample.reverse,
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(24.dp)
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = PhosphorMint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
