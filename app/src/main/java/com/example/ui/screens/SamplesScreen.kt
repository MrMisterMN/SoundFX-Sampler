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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.ui.components.MiniWaveformPreview
import com.example.ui.components.formatDurationShort
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.PitchViolet
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.samplePadColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SamplesScreen(
    uiState: StudioUiState,
    onGoToSlicer: () -> Unit,
    onTogglePlaySample: (SampleClipEntity) -> Unit,
    onOpenSampleEditor: (SampleClipEntity) -> Unit,
    onUpdateSample: (SampleClipEntity) -> Unit,
    onDeleteSample: (SampleClipEntity) -> Unit,
    onAddToSequence: (SampleClipEntity) -> Unit,
    onExportSample: (SampleClipEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var renamingSample by remember { mutableStateOf<SampleClipEntity?>(null) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (uiState.samples.isEmpty()) {
            EmptySamplesState(
                onGoToSlicer = onGoToSlicer,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .padding(24.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .fillMaxHeight(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "SAMPLE BANK",
                                style = MonoBadgeStyle,
                                color = PhosphorMint
                            )
                            Text(
                                text = "${uiState.samples.size} Cut ${if (uiState.samples.size == 1) "Sample" else "Samples"}",
                                style = MaterialTheme.typography.headlineSmall
                            )
                        }
                        Text(
                            text = "Tap Edit to trim & apply FX",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(items = uiState.samples, key = { it.id }) { sample ->
                    val isPlaying = uiState.playback.isPlaying &&
                        uiState.playback.source == PlaybackSource.SAMPLE &&
                        uiState.playback.activeSampleId == sample.id

                    SamplePadCard(
                        sample = sample,
                        isPlaying = isPlaying,
                        playProgress = if (isPlaying) uiState.playback.progress else null,
                        onTogglePlay = { onTogglePlaySample(sample) },
                        onOpenEditor = { onOpenSampleEditor(sample) },
                        onRenameClick = { renamingSample = sample },
                        onAddToSequence = { onAddToSequence(sample) },
                        onExportSample = { onExportSample(sample) },
                        onDeleteSample = { onDeleteSample(sample) }
                    )
                }

                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    renamingSample?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingSample = null },
            containerColor = StudioDeck,
            title = { Text("Rename Sample") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Sample Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = text.trim()
                        if (trimmed.isNotEmpty()) {
                            onUpdateSample(target.copy(name = trimmed))
                        }
                        renamingSample = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalCoral,
                        contentColor = StudioObsidian
                    )
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingSample = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SamplePadCard(
    sample: SampleClipEntity,
    isPlaying: Boolean,
    playProgress: Float?,
    onTogglePlay: () -> Unit,
    onOpenEditor: () -> Unit,
    onRenameClick: () -> Unit,
    onAddToSequence: () -> Unit,
    onExportSample: () -> Unit,
    onDeleteSample: () -> Unit
) {
    val accent = samplePadColor(sample.accentColorIndex)
    val isTrimmed = sample.safeTrimStartMs > 0L || sample.safeTrimEndMs < sample.originalDurationMs

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StudioDeck)
            .border(
                width = if (isPlaying) 1.5.dp else 1.dp,
                color = if (isPlaying) StudioAmber else StudioBorder,
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("sample_card_${sample.id}")
    ) {
        // Main Pad Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenEditor)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isPlaying) StudioAmber else accent.copy(alpha = 0.18f))
                    .border(1.5.dp, if (isPlaying) StudioAmber else accent, RoundedCornerShape(14.dp))
                    .clickable(onClick = onTogglePlay)
                    .testTag("play_sample_${sample.id}"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play_pause),
                    tint = if (isPlaying) StudioObsidian else accent,
                    modifier = Modifier.size(28.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = sample.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    IconButton(
                        onClick = onRenameClick,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Rename ${sample.name}",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Telemetry & Active FX Badges
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallStudioBadge(
                        text = String.format(Locale.US, "%.2fx", sample.speed),
                        color = StudioAmber
                    )
                    if (sample.resolvedSpeedMode == SpeedMode.PITCH_LOCK) {
                        SmallStudioBadge(text = "LOCK", color = PitchViolet)
                    }
                    if (abs(sample.pitchSemitones) > 0.05f) {
                        val sign = if (sample.pitchSemitones > 0f) "+" else ""
                        SmallStudioBadge(
                            text = String.format(Locale.US, "%s%.1fst", sign, sample.pitchSemitones),
                            color = PitchViolet
                        )
                    }
                    if (sample.reverbMix > 0.01f) {
                        SmallStudioBadge(
                            text = "VERB ${(sample.reverbMix * 100).roundToInt()}%",
                            color = PhosphorMint
                        )
                    }
                    if (sample.reverse) {
                        SmallStudioBadge(text = "REV", color = SignalCoral)
                    }
                    if (isTrimmed) {
                        SmallStudioBadge(text = "TRIM", color = accent)
                    }
                    Text(
                        text = formatDurationShort(sample.effectiveDurationMs),
                        style = MonoBadgeStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                MiniWaveformPreview(
                    peaks = sample.trimmedWaveformPeaks(),
                    accentColor = accent,
                    playProgress = playProgress,
                    reversed = sample.reverse,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                )
            }
        }

        // Action Bar Footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioObsidian.copy(alpha = 0.45f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onOpenEditor,
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("edit_sample_${sample.id}")
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Edit / Trim")
            }

            FilledTonalButton(
                onClick = onAddToSequence,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = PhosphorMint.copy(alpha = 0.16f),
                    contentColor = PhosphorMint
                ),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("add_to_seq_${sample.id}")
            ) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("Sequence", maxLines = 1)
            }

            FilledTonalButton(
                onClick = onExportSample,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = SignalCoral.copy(alpha = 0.18f),
                    contentColor = SignalCoral
                ),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("export_sample_${sample.id}")
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Export")
            }

            IconButton(
                onClick = onDeleteSample,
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
}

@Composable
private fun SmallStudioBadge(
    text: String,
    color: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MonoBadgeStyle,
            color = color
        )
    }
}

@Composable
private fun EmptySamplesState(
    onGoToSlicer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(StudioDeck)
            .border(1.dp, StudioBorder, RoundedCornerShape(20.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SignalCoral.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCut,
                contentDescription = null,
                tint = SignalCoral,
                modifier = Modifier.size(32.dp)
            )
        }
        Text(
            text = stringResource(R.string.empty_samples_title),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(R.string.empty_samples_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = onGoToSlicer,
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalCoral,
                contentColor = StudioObsidian
            ),
            modifier = Modifier.height(50.dp)
        ) {
            Text("Open Slicer Deck", fontWeight = FontWeight.Bold)
        }
    }
}
