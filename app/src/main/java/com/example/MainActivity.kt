package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.StudioTab
import com.example.ui.StudioViewModel
import com.example.ui.components.ExportBottomSheet
import com.example.ui.screens.DrumPadScreen
import com.example.ui.screens.SampleEditorScreen
import com.example.ui.screens.SamplesScreen
import com.example.ui.screens.SequencerScreen
import com.example.ui.screens.SlicerScreen
import com.example.ui.theme.ChopLabTheme
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.PhosphorMint
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.SignalCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioDeck
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            ChopLabTheme {
                ChopLabApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChopLabApp(
    viewModel: StudioViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Pending export file awaiting SAF CreateDocument destination
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    // Pending drum pad index awaiting direct SAF audio import
    var pendingImportPadIndex by remember { mutableStateOf<Int?>(null) }

    val supportedAudioMimeTypes = remember {
        arrayOf(
            "audio/mpeg",
            "audio/mp4",
            "video/mp4",
            "audio/x-m4a",
            "audio/wav",
            "audio/x-wav",
            "audio/flac",
            "audio/x-flac",
            "audio/*"
        )
    }

    // Zero-permission SAF Audio Importer supporting MP3, MP4/M4A, WAV, FLAC, and general audio
    val importAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudioFile(uri)
        }
    }

    // Zero-permission SAF Audio Importer directly targeting an individual drum pad
    val importPadAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetPad = pendingImportPadIndex
        pendingImportPadIndex = null
        if (uri != null && targetPad != null) {
            viewModel.importAudioFileToPad(uri, targetPad)
        }
    }

    // Zero-permission SAF Export File Saver
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val source = pendingSaveFile
        pendingSaveFile = null
        if (uri != null && source != null && source.exists()) {
            viewModel.saveExportFileToUri(source, uri)
        }
    }

    val launchImportPicker = {
        importAudioLauncher.launch(supportedAudioMimeTypes)
    }

    val launchPadImportPicker: (Int) -> Unit = { padIndex ->
        pendingImportPadIndex = padIndex
        importPadAudioLauncher.launch(supportedAudioMimeTypes)
    }

    val shareExportedFile: (File, String) -> Unit = { file, mime ->
        runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
        }
    }

    // Return from Sample Editor first, or back to Slicer tab from secondary tabs
    BackHandler(enabled = uiState.editingSample != null || uiState.activeTab != StudioTab.SLICER) {
        if (uiState.editingSample != null) {
            viewModel.closeSampleEditor()
        } else {
            viewModel.selectTab(StudioTab.SLICER)
        }
    }

    // Show status / error snackbars cleanly
    LaunchedEffect(uiState.statusBanner, uiState.errorBanner) {
        val msg = uiState.errorBanner ?: uiState.statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanners()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavigationRail) {
                NavigationRail(
                    containerColor = StudioDeck,
                    header = {
                        Box(
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SignalCoral.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCut,
                                contentDescription = null,
                                tint = SignalCoral
                            )
                        }
                    }
                ) {
                    StudioTab.entries.forEach { tab ->
                        val selected = uiState.activeTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(tab) },
                            icon = {
                                TabIconWithBadge(
                                    tab = tab,
                                    samplesCount = uiState.samples.size,
                                    padsLoadedCount = uiState.loadedDrumPadCount,
                                    sequenceCount = uiState.sequenceSteps.size
                                )
                            },
                            label = { Text(tabLabel(tab)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = StudioObsidian,
                                selectedTextColor = SignalCoral,
                                indicatorColor = SignalCoral
                            ),
                            modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = StudioObsidian,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.headlineSmall
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(StudioPanel)
                                        .border(1.dp, StudioBorder, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "STUDIO",
                                        style = MonoBadgeStyle,
                                        color = PhosphorMint
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = launchImportPicker,
                                modifier = Modifier.testTag("top_import_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FileOpen,
                                    contentDescription = stringResource(R.string.cd_import),
                                    tint = SignalCoral
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = StudioObsidian,
                            titleContentColor = MaterialTheme.colorScheme.onBackground
                        )
                    )
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        NavigationBar(
                            containerColor = StudioDeck,
                            tonalElevation = 0.dp
                        ) {
                            StudioTab.entries.forEach { tab ->
                                val selected = uiState.activeTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        TabIconWithBadge(
                                            tab = tab,
                                            samplesCount = uiState.samples.size,
                                            padsLoadedCount = uiState.loadedDrumPadCount,
                                            sequenceCount = uiState.sequenceSteps.size
                                        )
                                    },
                                    label = { Text(tabLabel(tab)) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = StudioObsidian,
                                        selectedTextColor = SignalCoral,
                                        indicatorColor = SignalCoral,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                },
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        val isError = uiState.errorBanner != null
                        Snackbar(
                            snackbarData = data,
                            containerColor = if (isError) SignalCrimson else StudioPanel,
                            contentColor = if (isError) StudioObsidian else PhosphorMint
                        )
                    }
                }
            ) { innerPadding ->
                val editingSample = uiState.editingSample
                if (editingSample != null) {
                    SampleEditorScreen(
                        sample = editingSample,
                        uiState = uiState,
                        onClose = viewModel::closeSampleEditor,
                        onTogglePlay = {
                            viewModel.toggleSamplePlayback(
                                sample = editingSample,
                                loop = uiState.sampleEditor.loopPreview
                            )
                        },
                        onToggleLoop = viewModel::toggleSampleEditorLoop,
                        onTrimFractionsChange = { s, e ->
                            viewModel.updateSampleTrimFractions(editingSample, s, e)
                        },
                        onNudgeTrimStart = { delta ->
                            viewModel.nudgeSampleTrimStart(editingSample, delta)
                        },
                        onNudgeTrimEnd = { delta ->
                            viewModel.nudgeSampleTrimEnd(editingSample, delta)
                        },
                        onResetTrim = { viewModel.resetSampleTrim(editingSample) },
                        onZoomChange = viewModel::setSampleEditorZoom,
                        onPinchZoom = viewModel::zoomSampleEditorBy,
                        onPanChange = viewModel::setSampleEditorPan,
                        onUpdateSample = viewModel::updateSample,
                        onAddToSequence = { viewModel.addSampleToSequence(editingSample) },
                        onExportSample = { viewModel.openExportForSample(editingSample) },
                        modifier = Modifier.padding(innerPadding)
                    )
                } else {
                    when (uiState.activeTab) {
                        StudioTab.SLICER -> SlicerScreen(
                            uiState = uiState,
                            onImportAudio = launchImportPicker,
                            onLoadDemoBeat = viewModel::loadDemoBeat,
                            onSelectTrack = viewModel::selectTrack,
                            onDeleteTrack = viewModel::deleteTrack,
                            onSelectionChange = viewModel::updateSelection,
                            onNudgeStart = viewModel::nudgeStartMs,
                            onNudgeEnd = viewModel::nudgeEndMs,
                            onZoomChange = viewModel::setZoomLevel,
                            onPinchZoom = viewModel::zoomSlicerBy,
                            onZoomToSelection = viewModel::zoomToSlicerSelection,
                            onPanChange = viewModel::setPanFraction,
                            onPreviewSpeedChange = viewModel::setPreviewSpeed,
                            onPreviewSpeedModeChange = viewModel::setPreviewSpeedMode,
                            onPreviewPitchChange = viewModel::setPreviewPitch,
                            onPreviewReverbMixChange = viewModel::setPreviewReverbMix,
                            onPreviewReverbRoomChange = viewModel::setPreviewReverbRoomSize,
                            onTogglePreviewReverse = viewModel::togglePreviewReverse,
                            onResetSlicerFx = viewModel::resetSlicerFx,
                            onToggleLoopPreview = viewModel::toggleLoopSlicerPreview,
                            onTogglePlayback = viewModel::toggleSlicerPlayback,
                            onCutSample = { viewModel.cutCurrentSelection() },
                            onAutoChop = viewModel::autoChopSelection,
                            modifier = Modifier.padding(innerPadding)
                        )

                        StudioTab.SAMPLES -> SamplesScreen(
                            uiState = uiState,
                            onGoToSlicer = { viewModel.selectTab(StudioTab.SLICER) },
                            onTogglePlaySample = { viewModel.toggleSamplePlayback(it) },
                            onOpenSampleEditor = { viewModel.openSampleEditor(it.id) },
                            onUpdateSample = viewModel::updateSample,
                            onDeleteSample = viewModel::deleteSample,
                            onAddToSequence = viewModel::addSampleToSequence,
                            onExportSample = viewModel::openExportForSample,
                            modifier = Modifier.padding(innerPadding)
                        )

                        StudioTab.PADS -> DrumPadScreen(
                            uiState = uiState,
                            onTriggerPad = { viewModel.triggerDrumPad(it) },
                            onOpenPadConfig = viewModel::openPadConfig,
                            onDismissPadConfig = viewModel::dismissPadConfig,
                            onAssignSampleToPad = viewModel::assignSampleToPad,
                            onUpdatePadSlot = viewModel::updateDrumPadSlot,
                            onClearPad = viewModel::clearDrumPad,
                            onClearAllPads = viewModel::clearAllDrumPads,
                            onImportAudioToPad = launchPadImportPicker,
                            onLoadStudio808Kit = viewModel::loadStudio808Kit,
                            onAutoFillFromBank = viewModel::autoFillPadsFromBank,
                            onStopAllVoices = viewModel::stopAllDrumPads,
                            onMasterVolumeChange = viewModel::setDrumMasterVolume,
                            onToggleRecordToSequence = viewModel::toggleDrumRecordToSequence,
                            onOpenSampleEditor = viewModel::openSampleEditor,
                            onGoToSlicer = { viewModel.selectTab(StudioTab.SLICER) },
                            modifier = Modifier.padding(innerPadding)
                        )

                        StudioTab.SEQUENCER -> SequencerScreen(
                            uiState = uiState,
                            onAddSampleToSequence = viewModel::addSampleToSequence,
                            onToggleSequencePlayback = viewModel::toggleSequencePlayback,
                            onToggleLoopSequence = viewModel::toggleLoopSequence,
                            onMoveStep = viewModel::moveSequenceStep,
                            onDuplicateStep = viewModel::duplicateSequenceStep,
                            onUpdateStep = viewModel::updateSequenceStep,
                            onRemoveStep = viewModel::removeSequenceStep,
                            onClearSequence = viewModel::clearSequence,
                            onExportSequence = viewModel::openExportForSequence,
                            onGoToSlicer = { viewModel.selectTab(StudioTab.SLICER) },
                            modifier = Modifier.padding(innerPadding)
                        )
                    }
                }
            }
        }
    }

    // High-Quality Export Modal Sheet
    val exportTarget = uiState.exportTarget
    if (exportTarget != null) {
        ExportBottomSheet(
            target = exportTarget,
            sequenceStepCount = uiState.sequenceSteps.size,
            isExporting = uiState.isExporting,
            exportStage = uiState.exportStage,
            lastResult = uiState.lastExportResult,
            recentExports = uiState.exportRecords,
            onDismiss = viewModel::dismissExportSheet,
            onConfirmExport = viewModel::performExport,
            onCancelExport = viewModel::cancelExport,
            onSaveWithPicker = { file, _ ->
                pendingSaveFile = file
                createDocumentLauncher.launch(file.name)
            },
            onSaveToMusic = { file, format ->
                viewModel.saveExportToMusicLibrary(file, format)
            },
            onShareFile = shareExportedFile,
            onDeleteRecord = viewModel::deleteExportRecord
        )
    }
}

@Composable
private fun tabLabel(tab: StudioTab): String = when (tab) {
    StudioTab.SLICER -> stringResource(R.string.tab_slicer)
    StudioTab.SAMPLES -> stringResource(R.string.tab_samples)
    StudioTab.PADS -> stringResource(R.string.tab_pads)
    StudioTab.SEQUENCER -> stringResource(R.string.tab_sequencer)
}

@Composable
private fun TabIconWithBadge(
    tab: StudioTab,
    samplesCount: Int,
    padsLoadedCount: Int,
    sequenceCount: Int
) {
    val icon = when (tab) {
        StudioTab.SLICER -> Icons.Rounded.ContentCut
        StudioTab.SAMPLES -> Icons.Rounded.GridView
        StudioTab.PADS -> Icons.Rounded.Apps
        StudioTab.SEQUENCER -> Icons.Rounded.QueueMusic
    }
    val count = when (tab) {
        StudioTab.SLICER -> 0
        StudioTab.SAMPLES -> samplesCount
        StudioTab.PADS -> padsLoadedCount
        StudioTab.SEQUENCER -> sequenceCount
    }
    if (count > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = PhosphorMint,
                    contentColor = StudioObsidian
                ) {
                    Text(count.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = null)
        }
    } else {
        Icon(imageVector = icon, contentDescription = null)
    }
}
