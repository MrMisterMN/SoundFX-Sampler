package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.example.data.SampleClipEntity
import com.example.data.SequenceStepEntity
import com.example.ui.StudioUiState
import com.example.ui.components.MiniWaveformPreview
import com.example.ui.components.formatDurationShort
import com.example.ui.components.formatTimecode
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.samplePadColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val StepSpeedOptions = listOf<Float?>(null, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val StepGapOptions = listOf(0, 100, 250, 500)

@Composable
fun SequencerScreen(
    uiState: StudioUiState,
    onAddSampleToSequence: (SampleClipEntity) -> Unit,
    onToggleSequencePlayback: () -> Unit,
    onToggleLoopSequence: () -> Unit,
    onMoveStep: (Long, Int) -> Unit,
    onDuplicateStep: (SequenceStepEntity) -> Unit,
    onUpdateStep: (SequenceStepEntity) -> Unit,
    onRemoveStep: (Long) -> Unit,
    onClearSequence: () -> Unit,
    onExportSequence: () -> Unit,
    onGoToSlicer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isSeqPlaying = uiState.playback.isPlaying && uiState.playback.source == PlaybackSource.SEQUENCE
    val samplesMap = uiState.samplesById

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 760.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Master Sequence Transport Deck
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(StudioDeck)
                        .border(1.dp, StudioBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "SEQUENCE ARRANGER",
                                style = MonoBadgeStyle,
                                color = PhosphorMint
                            )
                            Text(
                                text = "${uiState.sequenceSteps.size} Steps · ${
                                    formatTimecode(uiState.sequenceTotalDurationMs)
                                }",
                                style = MaterialTheme.typography.headlineSmall
                            )
                        }
                        if (uiState.sequenceSteps.isNotEmpty()) {
                            TextButton(onClick = onClearSequence) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear")
                            }
                        }
                    }

                    // Live Master Progress Bar
                    LinearProgressIndicator(
                        progress = { if (isSeqPlaying) uiState.playback.progress else 0f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = PhosphorMint,
                        trackColor = StudioObsidian
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onToggleSequencePlayback,
                            enabled = uiState.sequenceSteps.isNotEmpty(),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (isSeqPlaying) StudioAmber else PhosphorMint.copy(alpha = 0.18f),
                                contentColor = if (isSeqPlaying) StudioObsidian else PhosphorMint
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("play_sequence_button")
                        ) {
                            Icon(
                                imageVector = if (isSeqPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isSeqPlaying) "Stop" else "Play Order", fontWeight = FontWeight.Bold)
                        }

                        IconButton(
                            onClick = onToggleLoopSequence,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (uiState.loopSequence) PhosphorMint.copy(alpha = 0.16f) else StudioPanel
                                )
                                .border(
                                    1.dp,
                                    if (uiState.loopSequence) PhosphorMint else StudioBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .testTag("loop_sequence_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = stringResource(R.string.cd_loop),
                                tint = if (uiState.loopSequence) PhosphorMint else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = onExportSequence,
                            enabled = uiState.sequenceSteps.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalCoral,
                                contentColor = StudioObsidian
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("export_sequence_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export Mix", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Quick-Add Sample Pads Strip
            if (uiState.samples.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "TAP A SAMPLE TO APPEND TO ORDER",
                            style = MonoBadgeStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.samples.forEach { sample ->
                                val accent = samplePadColor(sample.accentColorIndex)
                                Row(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(accent.copy(alpha = 0.15f))
                                        .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                        .clickable { onAddSampleToSequence(sample) }
                                        .padding(horizontal = 12.dp)
                                        .testTag("quick_add_sample_${sample.id}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Add ${sample.name}",
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = sample.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.2fx", sample.speed),
                                        style = MonoBadgeStyle,
                                        color = accent
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Empty State or Ordered Step Cards
            if (uiState.sequenceSteps.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(StudioDeck)
                            .border(1.dp, StudioBorder, RoundedCornerShape(20.dp))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(PhosphorMint.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = PhosphorMint,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.empty_sequencer_title),
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = stringResource(R.string.empty_sequencer_subtitle),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (uiState.samples.isEmpty()) {
                            Button(
                                onClick = onGoToSlicer,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalCoral,
                                    contentColor = StudioObsidian
                                ),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Cut Your First Sample", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = uiState.sequenceSteps,
                    key = { _, step -> step.id }
                ) { index, step ->
                    val sample = samplesMap[step.sampleId]
                    if (sample != null) {
                        val isActiveStep = isSeqPlaying && uiState.playback.activeSequenceStepIndex == index
                        SequenceStepCard(
                            stepIndex = index,
                            totalSteps = uiState.sequenceSteps.size,
                            step = step,
                            sample = sample,
                            isActiveStep = isActiveStep,
                            onMoveUp = { onMoveStep(step.id, -1) },
                            onMoveDown = { onMoveStep(step.id, 1) },
                            onDuplicate = { onDuplicateStep(step) },
                            onUpdateStep = onUpdateStep,
                            onRemove = { onRemoveStep(step.id) }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SequenceStepCard(
    stepIndex: Int,
    totalSteps: Int,
    step: SequenceStepEntity,
    sample: SampleClipEntity,
    isActiveStep: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdateStep: (SequenceStepEntity) -> Unit,
    onRemove: () -> Unit
) {
    val accent = samplePadColor(sample.accentColorIndex)
    val effectiveSpeed = step.speedOverride ?: sample.speed
    val effectiveDurMs = ((sample.trimmedDurationMs / effectiveSpeed).roundToLong() + step.gapMs) * step.repeatCount

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isActiveStep) PhosphorMint.copy(alpha = 0.12f) else StudioDeck)
            .border(
                width = if (isActiveStep) 2.dp else 1.dp,
                color = if (isActiveStep) PhosphorMint else StudioBorder,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(12.dp)
            .testTag("sequence_step_$stepIndex"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Row with Step Number, Sample Info & Reorder Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isActiveStep) PhosphorMint else accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = String.format(Locale.US, "%02d", stepIndex + 1),
                    style = MonoTimecodeStyle,
                    color = if (isActiveStep) StudioObsidian else accent,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sample.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${String.format(Locale.US, "%.2fx", effectiveSpeed)} · ${step.repeatCount}x repeat · ${
                        formatDurationShort(effectiveDurMs)
                    }",
                    style = MonoBadgeStyle,
                    color = if (isActiveStep) PhosphorMint else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = stepIndex > 0,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = stringResource(R.string.cd_move_up),
                        tint = if (stepIndex > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = stepIndex < totalSteps - 1,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = stringResource(R.string.cd_move_down),
                        tint = if (stepIndex < totalSteps - 1) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                    )
                }
                IconButton(
                    onClick = onDuplicate,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_duplicate),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        MiniWaveformPreview(
            peaks = sample.trimmedWaveformPeaks(),
            accentColor = if (isActiveStep) PhosphorMint else accent,
            reversed = sample.reverse,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        )

        // Per-Step Speed Override Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SPEED",
                style = MonoBadgeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StepSpeedOptions.forEach { opt ->
                val selected = (opt == null && step.speedOverride == null) ||
                    (opt != null && step.speedOverride != null && abs(step.speedOverride - opt) < 0.02f)
                FilterChip(
                    selected = selected,
                    onClick = { onUpdateStep(step.copy(speedOverride = opt)) },
                    label = {
                        Text(
                            text = if (opt == null) "Clip" else "${opt}x",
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

        // Repeat Count & Gap Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LOOP",
                style = MonoBadgeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            listOf(1, 2, 3, 4).forEach { count ->
                FilterChip(
                    selected = step.repeatCount == count,
                    onClick = { onUpdateStep(step.copy(repeatCount = count)) },
                    label = { Text("${count}x", style = MonoBadgeStyle) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PhosphorMint,
                        selectedLabelColor = StudioObsidian
                    )
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "GAP",
                style = MonoBadgeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StepGapOptions.forEach { gap ->
                FilterChip(
                    selected = step.gapMs == gap,
                    onClick = { onUpdateStep(step.copy(gapMs = gap)) },
                    label = { Text("${gap}ms", style = MonoBadgeStyle) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalCoral,
                        selectedLabelColor = StudioObsidian
                    )
                )
            }
        }
    }
}
