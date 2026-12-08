package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.ExportConfig
import com.example.audio.ExportFormat
import com.example.audio.ExportResult
import com.example.data.ExportRecordEntity
import com.example.ui.ExportTarget
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBottomSheet(
    target: ExportTarget,
    sequenceStepCount: Int,
    isExporting: Boolean,
    exportStage: String?,
    lastResult: ExportResult?,
    recentExports: List<ExportRecordEntity>,
    onDismiss: () -> Unit,
    onConfirmExport: (ExportConfig) -> Unit,
    onCancelExport: () -> Unit,
    onSaveWithPicker: (File, ExportFormat) -> Unit,
    onSaveToMusic: (File, ExportFormat) -> Unit,
    onShareFile: (File, String) -> Unit,
    onDeleteRecord: (ExportRecordEntity) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val defaultName = remember(target) {
        when (target) {
            is ExportTarget.SingleSample -> target.sample.name
            ExportTarget.FullSequence -> "ChopShopSushi_Sequence"
        }
    }

    var fileName by remember(target) { mutableStateOf(defaultName) }
    var selectedFormat by remember { mutableStateOf(ExportFormat.WAV_24BIT) }
    var selectedSampleRate by remember { mutableIntStateOf(48000) }
    var normalizePeak by remember { mutableStateOf(true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioDeck,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SignalCoral.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = null,
                        tint = SignalCoral
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (target) {
                            is ExportTarget.SingleSample -> "Export Sample Clip"
                            ExportTarget.FullSequence -> "Export Full Sequence"
                        },
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = when (target) {
                            is ExportTarget.SingleSample -> "${target.sample.name} · ${
                                "%.2fx".format(target.sample.speed)
                            } speed"
                            ExportTarget.FullSequence -> "$sequenceStepCount ordered steps stitched in studio quality"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Filename Input
            OutlinedTextField(
                value = fileName,
                onValueChange = { fileName = it },
                label = { Text("Export File Name") },
                suffix = {
                    Text(
                        text = ".${selectedFormat.extension}",
                        style = MonoTimecodeStyle,
                        color = PhosphorMint
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("export_filename_input")
            )

            // High-Quality Format Selector
            Text(
                text = "HIGH-QUALITY FORMAT",
                style = MonoBadgeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { fmt ->
                    val isSelected = fmt == selectedFormat
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) SignalCoral.copy(alpha = 0.14f) else StudioPanel)
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) SignalCoral else StudioBorder,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { selectedFormat = fmt }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("export_format_${fmt.name.lowercase()}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = fmt.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isSelected) SignalCoral else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = fmt.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isSelected) SignalCoral else StudioObsidian
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = fmt.badge,
                                style = MonoBadgeStyle,
                                color = if (isSelected) StudioObsidian else PhosphorMint
                            )
                        }
                    }
                }
            }

            // Sample Rate & Normalize Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(44100 to "44.1 kHz", 48000 to "48.0 kHz").forEach { (sr, label) ->
                    val active = selectedSampleRate == sr
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) PhosphorMint.copy(alpha = 0.15f) else StudioPanel)
                            .border(
                                1.dp,
                                if (active) PhosphorMint else StudioBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { selectedSampleRate = sr },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MonoTimecodeStyle,
                            color = if (active) PhosphorMint else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioPanel)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Studio Peak Normalize (-0.5 dB)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Maximizes loudness cleanly without clipping",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = normalizePeak,
                    onCheckedChange = { normalizePeak = it },
                    modifier = Modifier.testTag("export_normalize_switch")
                )
            }

            // Primary Render CTA + Live Stage Progress & Cancel Action
            Button(
                onClick = {
                    onConfirmExport(
                        ExportConfig(
                            fileName = fileName,
                            format = selectedFormat,
                            targetSampleRate = selectedSampleRate,
                            normalizePeak = normalizePeak
                        )
                    )
                },
                enabled = !isExporting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SignalCoral,
                    contentColor = StudioObsidian
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("confirm_export_button")
            ) {
                if (isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = StudioObsidian,
                        strokeWidth = 2.5.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = exportStage ?: "Encoding Master Audio…",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Icon(Icons.Rounded.Download, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Render ${selectedFormat.label}", fontWeight = FontWeight.Bold)
                }
            }

            if (isExporting) {
                OutlinedButton(
                    onClick = onCancelExport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("cancel_export_button")
                ) {
                    Text("Cancel Export", fontWeight = FontWeight.SemiBold)
                }
            }

            // Export Ready Card with Save & Share actions
            if (lastResult != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PhosphorMint.copy(alpha = 0.12f))
                        .border(1.dp, PhosphorMint, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = PhosphorMint
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lastResult.file.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${lastResult.format.badge} · ${lastResult.sampleRate / 1000.0}kHz · ${
                                    formatDurationShort(lastResult.durationMs)
                                } · ${formatFileSize(lastResult.sizeBytes)}",
                                style = MonoBadgeStyle,
                                color = PhosphorMint
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onSaveWithPicker(lastResult.file, lastResult.format) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_export_picker_button")
                        ) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save As…", maxLines = 1)
                        }

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            FilledTonalButton(
                                onClick = { onSaveToMusic(lastResult.file, lastResult.format) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("save_export_music_button")
                            ) {
                                Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Music", maxLines = 1)
                            }
                        }

                        OutlinedButton(
                            onClick = { onShareFile(lastResult.file, lastResult.format.mimeType) },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("share_export_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share exported clip", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Recent Exports History
            if (recentExports.isNotEmpty()) {
                HorizontalDivider(color = StudioBorder)
                Text(
                    text = "RECENT EXPORTS",
                    style = MonoBadgeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentExports.take(5).forEach { record ->
                        val file = File(record.filePath)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioPanel)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = record.fileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${record.formatBadge} · ${formatDurationShort(record.durationMs)} · ${
                                        formatFileSize(record.sizeBytes)
                                    }",
                                    style = MonoBadgeStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (file.exists()) {
                                IconButton(onClick = { onShareFile(file, record.mimeType) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = "Share ${record.fileName}",
                                        tint = PhosphorMint
                                    )
                                }
                            }
                            IconButton(onClick = { onDeleteRecord(record) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete export record",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
