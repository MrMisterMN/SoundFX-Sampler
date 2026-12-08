package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioDecoderEngine
import com.example.audio.AudioDspProcessor
import com.example.audio.AudioExportEngine
import com.example.audio.AudioPlaybackEngine
import com.example.audio.DrumPadAudioEngine
import com.example.audio.ExportConfig
import com.example.audio.ExportFormat
import com.example.audio.ExportResult
import com.example.audio.PlaybackSource
import com.example.audio.PlaybackState
import com.example.audio.SpeedMode
import com.example.data.AudioTrackEntity
import com.example.data.ChopLabDatabase
import com.example.data.DrumPadSlotEntity
import com.example.data.ExportRecordEntity
import com.example.data.SampleClipEntity
import com.example.data.SequenceStepEntity
import com.example.data.StudioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToLong

enum class StudioTab {
    SLICER, SAMPLES, PADS, SEQUENCER
}

sealed interface ExportTarget {
    data class SingleSample(val sample: SampleClipEntity) : ExportTarget
    data object FullSequence : ExportTarget
}

data class SlicerDeckState(
    val selectedTrackId: Long? = null,
    val startFraction: Float = 0.0f,
    val endFraction: Float = 0.25f,
    val zoomLevel: Float = 1.0f,
    val panFraction: Float = 0.0f,
    val previewSpeed: Float = 1.0f,
    val previewSpeedMode: SpeedMode = SpeedMode.TAPE_VARISPEED,
    val previewPitchSemitones: Float = 0f,
    val previewReverbMix: Float = 0f,
    val previewReverbRoomSize: Float = 0.55f,
    val previewReverse: Boolean = false,
    val loopPreview: Boolean = true,
    val zoomedRegionPeaks: List<Float>? = null
) {
    val viewSpan: Float get() = (1f / zoomLevel.coerceIn(1f, 32f))
    val viewStartFraction: Float get() = (panFraction * (1f - viewSpan)).coerceIn(0f, 1f - viewSpan)
    val viewEndFraction: Float get() = (viewStartFraction + viewSpan).coerceAtMost(1f)
}

data class SampleEditorViewState(
    val editingSampleId: Long? = null,
    val draftSample: SampleClipEntity? = null,
    val zoomLevel: Float = 1.0f,
    val panFraction: Float = 0.0f,
    val loopPreview: Boolean = false,
    val zoomedRegionPeaks: List<Float>? = null
) {
    val viewSpan: Float get() = (1f / zoomLevel.coerceIn(1f, 16f))
    val viewStartFraction: Float get() = (panFraction * (1f - viewSpan)).coerceIn(0f, 1f - viewSpan)
    val viewEndFraction: Float get() = (viewStartFraction + viewSpan).coerceAtMost(1f)
}

private data class TrackSlicerBookmark(
    val startFraction: Float,
    val endFraction: Float,
    val zoomLevel: Float,
    val panFraction: Float
)

data class DrumPadDeckState(
    val masterVolume: Float = 0.95f,
    val recordToSequence: Boolean = false,
    val padHitCounters: Map<Int, Int> = emptyMap(),
    val configuringPadIndex: Int? = null,
    val isLoadingKit: Boolean = false,
    val loadingPadIndices: Set<Int> = emptySet(),
    val loadedPadIndices: Set<Int> = emptySet()
)

data class StudioUiState(
    val activeTab: StudioTab = StudioTab.SLICER,
    val tracks: List<AudioTrackEntity> = emptyList(),
    val samples: List<SampleClipEntity> = emptyList(),
    val sequenceSteps: List<SequenceStepEntity> = emptyList(),
    val exportRecords: List<ExportRecordEntity> = emptyList(),
    val drumPadSlots: List<DrumPadSlotEntity> = emptyList(),
    val slicer: SlicerDeckState = SlicerDeckState(),
    val sampleEditor: SampleEditorViewState = SampleEditorViewState(),
    val drumDeck: DrumPadDeckState = DrumPadDeckState(),
    val playback: PlaybackState = PlaybackState(),
    val isPreparingPlayback: Boolean = false,
    val loopSequence: Boolean = false,
    val isImporting: Boolean = false,
    val isCutting: Boolean = false,
    val isExporting: Boolean = false,
    val exportStage: String? = null,
    val exportTarget: ExportTarget? = null,
    val lastExportResult: ExportResult? = null,
    val statusBanner: String? = null,
    val errorBanner: String? = null
) {
    val activeTrack: AudioTrackEntity?
        get() = tracks.firstOrNull { it.id == slicer.selectedTrackId } ?: tracks.firstOrNull()

    val samplesById: Map<Long, SampleClipEntity>
        get() = samples.associateBy { it.id }

    val editingSample: SampleClipEntity?
        get() {
            val id = sampleEditor.editingSampleId ?: return null
            val draft = sampleEditor.draftSample
            return if (draft != null && draft.id == id) {
                draft
            } else {
                samples.firstOrNull { it.id == id }
            }
        }

    val selectionStartMs: Long
        get() = activeTrack?.let { (slicer.startFraction * it.durationMs).roundToLong() } ?: 0L

    val selectionEndMs: Long
        get() = activeTrack?.let { (slicer.endFraction * it.durationMs).roundToLong() } ?: 0L

    val selectionDurationMs: Long
        get() = (selectionEndMs - selectionStartMs).coerceAtLeast(0L)

    val sequenceTotalDurationMs: Long
        get() {
            val map = samplesById
            return sequenceSteps.sumOf { step ->
                val sample = map[step.sampleId] ?: return@sumOf 0L
                val speed = (step.speedOverride ?: sample.speed).coerceIn(0.25f, 3.0f)
                val single = (sample.trimmedDurationMs / speed).roundToLong() + step.gapMs
                single * step.repeatCount.coerceIn(1, 8)
            }
        }
    val drumPadSlotsByIndex: Map<Int, DrumPadSlotEntity>
        get() = drumPadSlots.associateBy { it.padIndex }

    fun padSlot(index: Int): DrumPadSlotEntity =
        drumPadSlotsByIndex[index] ?: DrumPadSlotEntity(padIndex = index)

    val loadedDrumPadCount: Int
        get() {
            val map = samplesById
            return (0..8).count { idx ->
                val sid = padSlot(idx).sampleId
                sid != null && map.containsKey(sid)
            }
        }
}

private data class LocalControlsState(
    val activeTab: StudioTab = StudioTab.SLICER,
    val slicer: SlicerDeckState = SlicerDeckState(),
    val sampleEditor: SampleEditorViewState = SampleEditorViewState(),
    val drumDeck: DrumPadDeckState = DrumPadDeckState(),
    val isPreparingPlayback: Boolean = false,
    val loopSequence: Boolean = false,
    val isImporting: Boolean = false,
    val isCutting: Boolean = false,
    val isExporting: Boolean = false,
    val exportStage: String? = null,
    val exportTarget: ExportTarget? = null,
    val lastExportResult: ExportResult? = null,
    val statusBanner: String? = null,
    val errorBanner: String? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val database = ChopLabDatabase.getInstance(application)
    private val decoder = AudioDecoderEngine(application)
    private val exporter = AudioExportEngine(application)
    private val repository = StudioRepository(application, database.studioDao(), decoder, exporter)
    private val playbackEngine = AudioPlaybackEngine()
    private val drumPadEngine = DrumPadAudioEngine()

    private val localState = MutableStateFlow(LocalControlsState())
    private val trackBookmarks = mutableMapOf<Long, TrackSlicerBookmark>()
    private val padBufferSignatures = mutableMapOf<Int, String>()
    private val padRenderJobs = mutableMapOf<Int, Job>()
    private var slicerPeakJob: Job? = null
    private var editorPeakJob: Job? = null
    private var editorFlushJob: Job? = null
    private var playbackPrepareJob: Job? = null
    private var exportJob: Job? = null

    init {
        observeAndPreloadDrumPads()
    }

    val uiState: StateFlow<StudioUiState> = combine(
        repository.tracks,
        repository.samples,
        repository.sequenceSteps,
        repository.exportRecords,
        repository.drumPads,
        playbackEngine.state,
        localState
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val tracks = args[0] as List<AudioTrackEntity>
        @Suppress("UNCHECKED_CAST")
        val samples = args[1] as List<SampleClipEntity>
        @Suppress("UNCHECKED_CAST")
        val steps = args[2] as List<SequenceStepEntity>
        @Suppress("UNCHECKED_CAST")
        val exports = args[3] as List<ExportRecordEntity>
        @Suppress("UNCHECKED_CAST")
        val drumPads = args[4] as List<DrumPadSlotEntity>
        val playback = args[5] as PlaybackState
        val local = args[6] as LocalControlsState

        StudioUiState(
            activeTab = local.activeTab,
            tracks = tracks,
            samples = samples,
            sequenceSteps = steps,
            exportRecords = exports,
            drumPadSlots = drumPads,
            slicer = local.slicer,
            sampleEditor = local.sampleEditor,
            drumDeck = local.drumDeck,
            playback = playback,
            isPreparingPlayback = local.isPreparingPlayback,
            loopSequence = local.loopSequence,
            isImporting = local.isImporting,
            isCutting = local.isCutting,
            isExporting = local.isExporting,
            exportStage = local.exportStage,
            exportTarget = local.exportTarget,
            lastExportResult = local.lastExportResult,
            statusBanner = local.statusBanner,
            errorBanner = local.errorBanner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StudioUiState()
    )

    fun selectTab(tab: StudioTab) {
        flushPendingSampleDraftNow()
        localState.update {
            it.copy(
                activeTab = tab,
                sampleEditor = SampleEditorViewState()
            )
        }
    }

    fun clearBanners() {
        localState.update { it.copy(statusBanner = null, errorBanner = null) }
    }

    // --- Import & Track Selection ---

    fun importAudioFile(uri: Uri) {
        viewModelScope.launch {
            playbackEngine.stop()
            localState.update { it.copy(isImporting = true, errorBanner = null, statusBanner = null) }
            runCatching { repository.importTrackFromUri(uri) }
                .onSuccess { track ->
                    localState.update {
                        it.copy(
                            isImporting = false,
                            activeTab = StudioTab.SLICER,
                            slicer = SlicerDeckState(
                                selectedTrackId = track.id,
                                startFraction = 0.0f,
                                endFraction = if (track.durationMs > 8000L) 0.25f else 0.5f
                            ),
                            statusBanner = "Loaded ${track.title} (${track.sourceFormat})"
                        )
                    }
                }
                .onFailure { err ->
                    localState.update {
                        it.copy(
                            isImporting = false,
                            errorBanner = err.message ?: "Unable to decode selected audio file."
                        )
                    }
                }
        }
    }

    fun loadDemoBeat() {
        viewModelScope.launch {
            playbackEngine.stop()
            localState.update { it.copy(isImporting = true, errorBanner = null, statusBanner = null) }
            runCatching { repository.loadDemoBeat() }
                .onSuccess { track ->
                    localState.update {
                        it.copy(
                            isImporting = false,
                            activeTab = StudioTab.SLICER,
                            slicer = SlicerDeckState(
                                selectedTrackId = track.id,
                                startFraction = 0.0f,
                                endFraction = 0.25f
                            ),
                            statusBanner = "Loaded 120 BPM studio demo beat — ready to chop!"
                        )
                    }
                }
                .onFailure { err ->
                    localState.update {
                        it.copy(isImporting = false, errorBanner = err.message ?: "Failed to create demo beat.")
                    }
                }
        }
    }

    fun selectTrack(trackId: Long) {
        playbackPrepareJob?.cancel()
        playbackEngine.stop()
        // Persist departing track's IN/OUT & zoom state before switching
        val departingTrackId = uiState.value.activeTrack?.id
        if (departingTrackId != null) {
            val s = localState.value.slicer
            trackBookmarks[departingTrackId] = TrackSlicerBookmark(
                startFraction = s.startFraction,
                endFraction = s.endFraction,
                zoomLevel = s.zoomLevel,
                panFraction = s.panFraction
            )
        }
        val restored = trackBookmarks[trackId]
        localState.update {
            it.copy(
                isPreparingPlayback = false,
                slicer = SlicerDeckState(
                    selectedTrackId = trackId,
                    startFraction = restored?.startFraction ?: 0.0f,
                    endFraction = restored?.endFraction ?: 0.25f,
                    zoomLevel = restored?.zoomLevel ?: 1.0f,
                    panFraction = restored?.panFraction ?: 0.0f
                )
            )
        }
        if ((restored?.zoomLevel ?: 1.0f) > 1.15f) {
            refreshSlicerZoomPeaks()
        }
    }

    fun deleteTrack(track: AudioTrackEntity) {
        viewModelScope.launch {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            trackBookmarks.remove(track.id)
            repository.deleteTrack(track)
            localState.update {
                val nextSelected = if (it.slicer.selectedTrackId == track.id) null else it.slicer.selectedTrackId
                it.copy(
                    isPreparingPlayback = false,
                    slicer = it.slicer.copy(selectedTrackId = nextSelected, zoomedRegionPeaks = null),
                    statusBanner = "Removed track ${track.title}"
                )
            }
        }
    }

    // --- Waveform Slicer Controls (Pinch Zoom up to 32x + High-Res Dynamic Peaks + FX) ---

    fun updateSelection(startFrac: Float, endFrac: Float) {
        val minGap = 0.002f
        val safeStart = startFrac.coerceIn(0f, 1f - minGap)
        val safeEnd = endFrac.coerceIn(safeStart + minGap, 1f)
        localState.update {
            it.copy(slicer = it.slicer.copy(startFraction = safeStart, endFraction = safeEnd))
        }
    }

    fun nudgeStartMs(deltaMs: Long) {
        val track = uiState.value.activeTrack ?: return
        if (track.durationMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / track.durationMs.toFloat()
        val cur = localState.value.slicer
        updateSelection(cur.startFraction + deltaFrac, cur.endFraction)
    }

    fun nudgeEndMs(deltaMs: Long) {
        val track = uiState.value.activeTrack ?: return
        if (track.durationMs <= 0L) return
        val deltaFrac = deltaMs.toFloat() / track.durationMs.toFloat()
        val cur = localState.value.slicer
        updateSelection(cur.startFraction, cur.endFraction + deltaFrac)
    }

    fun setZoomLevel(zoom: Float) {
        localState.update { state ->
            val clamped = zoom.coerceIn(1f, 32f)
            val center = (state.slicer.startFraction + state.slicer.endFraction) / 2f
            val span = 1f / clamped
            val maxStart = (1f - span).coerceAtLeast(0.0001f)
            val idealStart = (center - span / 2f).coerceIn(0f, 1f - span)
            val pan = if (clamped <= 1.01f) 0f else (idealStart / maxStart).coerceIn(0f, 1f)
            state.copy(
                slicer = state.slicer.copy(
                    zoomLevel = clamped,
                    panFraction = pan,
                    zoomedRegionPeaks = if (clamped <= 1.05f) null else state.slicer.zoomedRegionPeaks
                )
            )
        }
        refreshSlicerZoomPeaks()
    }

    fun zoomSlicerBy(zoomMultiplier: Float, panDeltaFraction: Float = 0f) {
        localState.update { state ->
            val cur = state.slicer
            val newZoom = (cur.zoomLevel * zoomMultiplier).coerceIn(1f, 32f)
            val oldCenter = (cur.viewStartFraction + cur.viewEndFraction) / 2f
            val newSpan = 1f / newZoom
            val shiftedStart = (oldCenter - newSpan / 2f + panDeltaFraction * newSpan)
                .coerceIn(0f, (1f - newSpan).coerceAtLeast(0f))
            val newPan = if (newZoom <= 1.01f) 0f else (shiftedStart / (1f - newSpan).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
            state.copy(
                slicer = cur.copy(
                    zoomLevel = newZoom,
                    panFraction = newPan,
                    zoomedRegionPeaks = if (newZoom <= 1.05f) null else cur.zoomedRegionPeaks
                )
            )
        }
        refreshSlicerZoomPeaks()
    }

    fun zoomToSlicerSelection() {
        val cur = localState.value.slicer
        val selWidth = (cur.endFraction - cur.startFraction).coerceAtLeast(0.03f)
        // Add ~25% breathing margin around selection
        val targetZoom = (1f / (selWidth * 1.25f)).coerceIn(1f, 32f)
        setZoomLevel(targetZoom)
    }

    fun setPanFraction(pan: Float) {
        localState.update {
            it.copy(slicer = it.slicer.copy(panFraction = pan.coerceIn(0f, 1f)))
        }
        refreshSlicerZoomPeaks()
    }

    private fun refreshSlicerZoomPeaks() {
        val track = uiState.value.activeTrack ?: return
        val slicer = localState.value.slicer
        if (slicer.zoomLevel <= 1.15f) {
            slicerPeakJob?.cancel()
            localState.update { it.copy(slicer = it.slicer.copy(zoomedRegionPeaks = null)) }
            return
        }
        slicerPeakJob?.cancel()
        slicerPeakJob = viewModelScope.launch {
            delay(55L) // smooth debounce during continuous pinch-zoom / pan
            val s = localState.value.slicer
            val startMs = (s.viewStartFraction * track.durationMs).roundToLong()
            val endMs = (s.viewEndFraction * track.durationMs).roundToLong()
            if (endMs > startMs + 5L) {
                runCatching {
                    repository.computeRegionWaveformPeaks(track.workingWavPath, startMs, endMs, numBins = 140)
                }.onSuccess { regionPeaks ->
                    localState.update { it.copy(slicer = it.slicer.copy(zoomedRegionPeaks = regionPeaks)) }
                }
            }
        }
    }

    fun setPreviewSpeed(speed: Float) {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewSpeed = speed.coerceIn(0.25f, 3.0f)))
        }
    }

    fun setPreviewSpeedMode(mode: SpeedMode) {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewSpeedMode = mode))
        }
    }

    fun setPreviewPitch(semitones: Float) {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewPitchSemitones = semitones.coerceIn(-12f, 12f)))
        }
    }

    fun setPreviewReverbMix(mix: Float) {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewReverbMix = mix.coerceIn(0f, 1f)))
        }
    }

    fun setPreviewReverbRoomSize(roomSize: Float) {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewReverbRoomSize = roomSize.coerceIn(0.15f, 0.95f)))
        }
    }

    fun togglePreviewReverse() {
        localState.update {
            it.copy(slicer = it.slicer.copy(previewReverse = !it.slicer.previewReverse))
        }
    }

    fun resetSlicerFx() {
        localState.update {
            it.copy(
                slicer = it.slicer.copy(
                    previewPitchSemitones = 0f,
                    previewReverbMix = 0f,
                    previewReverbRoomSize = 0.55f,
                    previewReverse = false
                )
            )
        }
    }

    fun toggleLoopSlicerPreview() {
        localState.update {
            it.copy(slicer = it.slicer.copy(loopPreview = !it.slicer.loopPreview))
        }
    }

    fun toggleSlicerPlayback() {
        val current = uiState.value
        if (current.playback.isPlaying && current.playback.source == PlaybackSource.SLICER) {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            localState.update { it.copy(isPreparingPlayback = false) }
            return
        }
        val track = current.activeTrack ?: return
        val startMs = current.selectionStartMs
        val endMs = current.selectionEndMs
        val s = current.slicer

        playbackPrepareJob?.cancel()
        val hasFx = AudioDspProcessor.hasActiveFx(
            speed = s.previewSpeed,
            pitchSemitones = s.previewPitchSemitones,
            reverbMix = s.previewReverbMix,
            reverse = s.previewReverse
        )

        if (!hasFx) {
            // Instant direct-from-disk streaming for dry selections of any length (3–10+ min)
            val wavFile = File(track.workingWavPath)
            if (!wavFile.exists()) {
                localState.update { it.copy(errorBanner = "Source audio file is missing.") }
                return
            }
            playbackEngine.playWavSliceStreaming(
                wavFile = wavFile,
                startMs = startMs,
                endMs = endMs,
                source = PlaybackSource.SLICER,
                loop = s.loopPreview
            )
            return
        }

        playbackPrepareJob = viewModelScope.launch {
            localState.update { it.copy(isPreparingPlayback = true, errorBanner = null) }
            runCatching {
                repository.renderTrackSelectionBuffer(
                    track = track,
                    startMs = startMs,
                    endMs = endMs,
                    speed = s.previewSpeed,
                    speedMode = s.previewSpeedMode,
                    pitchSemitones = s.previewPitchSemitones,
                    reverbMix = s.previewReverbMix,
                    reverbRoomSize = s.previewReverbRoomSize,
                    reverse = s.previewReverse
                )
            }.onSuccess { buffer ->
                localState.update { it.copy(isPreparingPlayback = false) }
                val dryDurationMs = if (s.previewReverbMix > 0.005f) {
                    ((endMs - startMs).coerceAtLeast(20L) / s.previewSpeed.coerceIn(0.25f, 3.0f)).roundToLong()
                } else {
                    null
                }
                playbackEngine.playBuffer(
                    buffer = buffer,
                    source = PlaybackSource.SLICER,
                    loop = s.loopPreview,
                    dryDurationMs = dryDurationMs
                )
            }.onFailure { err ->
                if (err !is CancellationException) {
                    localState.update {
                        it.copy(
                            isPreparingPlayback = false,
                            errorBanner = err.message ?: "Playback failed."
                        )
                    }
                } else {
                    localState.update { it.copy(isPreparingPlayback = false) }
                }
            }
        }
    }

    fun cutCurrentSelection(customName: String? = null) {
        val current = uiState.value
        val track = current.activeTrack ?: return
        val nextNum = current.samples.size + 1
        val clipName = customName?.trim().takeIf { !it.isNullOrBlank() } ?: "Chop %02d".format(nextNum)
        val colorIdx = current.samples.size
        val s = current.slicer

        viewModelScope.launch {
            localState.update { it.copy(isCutting = true, errorBanner = null) }
            runCatching {
                repository.cutSampleFromTrack(
                    track = track,
                    name = clipName,
                    startMs = current.selectionStartMs,
                    endMs = current.selectionEndMs,
                    speed = s.previewSpeed,
                    speedMode = s.previewSpeedMode,
                    pitchSemitones = s.previewPitchSemitones,
                    reverbMix = s.previewReverbMix,
                    reverbRoomSize = s.previewReverbRoomSize,
                    reverse = s.previewReverse,
                    accentColorIndex = colorIdx
                )
            }.onSuccess { saved ->
                localState.update {
                    it.copy(
                        isCutting = false,
                        statusBanner = "Cut \"${saved.name}\" (${saved.effectiveDurationMs}ms) to Sample Bank"
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(isCutting = false, errorBanner = err.message ?: "Could not cut sample.")
                }
            }
        }
    }

    fun autoChopSelection(sliceCount: Int = 4) {
        val current = uiState.value
        val track = current.activeTrack ?: return
        val baseCount = current.samples.size
        val s = current.slicer

        viewModelScope.launch {
            localState.update { it.copy(isCutting = true, errorBanner = null) }
            runCatching {
                val regionStart = current.selectionStartMs
                val regionEnd = current.selectionEndMs
                val span = (regionEnd - regionStart).coerceAtLeast(200L)
                val step = span / sliceCount
                for (i in 0 until sliceCount) {
                    val start = regionStart + i * step
                    val end = if (i == sliceCount - 1) regionEnd else start + step
                    repository.cutSampleFromTrack(
                        track = track,
                        name = "Slice %02d".format(baseCount + i + 1),
                        startMs = start,
                        endMs = end,
                        speed = s.previewSpeed,
                        speedMode = s.previewSpeedMode,
                        pitchSemitones = s.previewPitchSemitones,
                        reverbMix = s.previewReverbMix,
                        reverbRoomSize = s.previewReverbRoomSize,
                        reverse = s.previewReverse,
                        accentColorIndex = baseCount + i
                    )
                }
            }.onSuccess {
                localState.update {
                    it.copy(
                        isCutting = false,
                        statusBanner = "Auto-chopped $sliceCount equal samples into Sample Bank"
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(isCutting = false, errorBanner = err.message ?: "Auto-chop failed.")
                }
            }
        }
    }

    // --- Precision Sample Editor Actions ---

    fun openSampleEditor(sampleId: Long) {
        playbackPrepareJob?.cancel()
        playbackEngine.stop()
        val existing = uiState.value.samples.firstOrNull { it.id == sampleId }
        localState.update {
            it.copy(
                isPreparingPlayback = false,
                sampleEditor = SampleEditorViewState(
                    editingSampleId = sampleId,
                    draftSample = existing,
                    zoomLevel = 1.0f,
                    panFraction = 0.0f
                )
            )
        }
    }

    fun closeSampleEditor() {
        flushPendingSampleDraftNow()
        playbackPrepareJob?.cancel()
        playbackEngine.stop()
        editorPeakJob?.cancel()
        localState.update {
            it.copy(
                isPreparingPlayback = false,
                sampleEditor = SampleEditorViewState()
            )
        }
    }

    /**
     * Applies slider/trim changes optimistically in memory for 60 fps responsiveness and
     * flushes the update to Room after a 150 ms debounce window.
     */
    fun updateEditingSampleDraft(updated: SampleClipEntity) {
        localState.update { state ->
            if (state.sampleEditor.editingSampleId == updated.id) {
                state.copy(sampleEditor = state.sampleEditor.copy(draftSample = updated))
            } else {
                state
            }
        }
        editorFlushJob?.cancel()
        editorFlushJob = viewModelScope.launch {
            delay(150L)
            repository.updateSample(updated)
        }
    }

    private fun flushPendingSampleDraftNow(): SampleClipEntity? {
        val draft = localState.value.sampleEditor.draftSample ?: return null
        if (editorFlushJob?.isActive == true) {
            editorFlushJob?.cancel()
            editorFlushJob = null
            viewModelScope.launch {
                repository.updateSample(draft)
            }
        }
        return draft
    }

    fun setSampleEditorZoom(zoom: Float) {
        val sample = uiState.value.editingSample ?: return
        val dur = sample.originalDurationMs.coerceAtLeast(1L).toFloat()
        val selCenter = ((sample.safeTrimStartMs + sample.safeTrimEndMs) / 2f) / dur
        localState.update { state ->
            val clamped = zoom.coerceIn(1f, 16f)
            val span = 1f / clamped
            val maxStart = (1f - span).coerceAtLeast(0.0001f)
            val idealStart = (selCenter - span / 2f).coerceIn(0f, 1f - span)
            val pan = if (clamped <= 1.01f) 0f else (idealStart / maxStart).coerceIn(0f, 1f)
            state.copy(
                sampleEditor = state.sampleEditor.copy(
                    zoomLevel = clamped,
                    panFraction = pan,
                    zoomedRegionPeaks = if (clamped <= 1.05f) null else state.sampleEditor.zoomedRegionPeaks
                )
            )
        }
        refreshSampleEditorZoomPeaks()
    }

    fun zoomSampleEditorBy(zoomMultiplier: Float, panDeltaFraction: Float = 0f) {
        localState.update { state ->
            val cur = state.sampleEditor
            val newZoom = (cur.zoomLevel * zoomMultiplier).coerceIn(1f, 16f)
            val oldCenter = (cur.viewStartFraction + cur.viewEndFraction) / 2f
            val newSpan = 1f / newZoom
            val shiftedStart = (oldCenter - newSpan / 2f + panDeltaFraction * newSpan)
                .coerceIn(0f, (1f - newSpan).coerceAtLeast(0f))
            val newPan = if (newZoom <= 1.01f) 0f else (shiftedStart / (1f - newSpan).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
            state.copy(
                sampleEditor = cur.copy(
                    zoomLevel = newZoom,
                    panFraction = newPan,
                    zoomedRegionPeaks = if (newZoom <= 1.05f) null else cur.zoomedRegionPeaks
                )
            )
        }
        refreshSampleEditorZoomPeaks()
    }

    fun setSampleEditorPan(pan: Float) {
        localState.update {
            it.copy(sampleEditor = it.sampleEditor.copy(panFraction = pan.coerceIn(0f, 1f)))
        }
        refreshSampleEditorZoomPeaks()
    }

    fun toggleSampleEditorLoop() {
        localState.update {
            it.copy(sampleEditor = it.sampleEditor.copy(loopPreview = !it.sampleEditor.loopPreview))
        }
    }

    private fun refreshSampleEditorZoomPeaks() {
        val sample = uiState.value.editingSample ?: return
        val editor = localState.value.sampleEditor
        if (editor.zoomLevel <= 1.15f) {
            editorPeakJob?.cancel()
            localState.update { it.copy(sampleEditor = it.sampleEditor.copy(zoomedRegionPeaks = null)) }
            return
        }
        editorPeakJob?.cancel()
        editorPeakJob = viewModelScope.launch {
            delay(50L)
            val e = localState.value.sampleEditor
            val startMs = (e.viewStartFraction * sample.originalDurationMs).roundToLong()
            val endMs = (e.viewEndFraction * sample.originalDurationMs).roundToLong()
            if (endMs > startMs + 5L) {
                runCatching {
                    repository.computeRegionWaveformPeaks(sample.clipWavPath, startMs, endMs, numBins = 140)
                }.onSuccess { peaks ->
                    localState.update { it.copy(sampleEditor = it.sampleEditor.copy(zoomedRegionPeaks = peaks)) }
                }
            }
        }
    }

    fun updateSampleTrimFractions(sample: SampleClipEntity, startFrac: Float, endFrac: Float) {
        val dur = sample.originalDurationMs.coerceAtLeast(20L)
        val minLenMs = 20L.coerceAtMost(dur)
        val newStart = (startFrac * dur).roundToLong().coerceIn(0L, (dur - minLenMs).coerceAtLeast(0L))
        val newEnd = (endFrac * dur).roundToLong().coerceIn(newStart + minLenMs, dur)
        updateEditingSampleDraft(sample.copy(trimStartMs = newStart, trimEndMs = newEnd))
    }

    fun nudgeSampleTrimStart(sample: SampleClipEntity, deltaMs: Long) {
        val curEnd = sample.safeTrimEndMs
        val newStart = (sample.safeTrimStartMs + deltaMs).coerceIn(0L, (curEnd - 20L).coerceAtLeast(0L))
        updateEditingSampleDraft(sample.copy(trimStartMs = newStart, trimEndMs = curEnd))
    }

    fun nudgeSampleTrimEnd(sample: SampleClipEntity, deltaMs: Long) {
        val dur = sample.originalDurationMs.coerceAtLeast(20L)
        val curStart = sample.safeTrimStartMs
        val newEnd = (sample.safeTrimEndMs + deltaMs).coerceIn((curStart + 20L).coerceAtMost(dur), dur)
        updateEditingSampleDraft(sample.copy(trimStartMs = curStart, trimEndMs = newEnd))
    }

    fun resetSampleTrim(sample: SampleClipEntity) {
        updateEditingSampleDraft(sample.copy(trimStartMs = 0L, trimEndMs = sample.originalDurationMs))
    }

    // --- Samples Bank Actions ---

    fun toggleSamplePlayback(sample: SampleClipEntity, loop: Boolean = false) {
        val latest = flushPendingSampleDraftNow()?.takeIf { it.id == sample.id } ?: sample
        val pb = uiState.value.playback
        if (pb.isPlaying && pb.source == PlaybackSource.SAMPLE && pb.activeSampleId == latest.id) {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            localState.update { it.copy(isPreparingPlayback = false) }
            return
        }

        playbackPrepareJob?.cancel()
        val hasFx = AudioDspProcessor.hasActiveFx(
            speed = latest.speed,
            pitchSemitones = latest.pitchSemitones,
            reverbMix = latest.reverbMix,
            reverse = latest.reverse,
            gain = latest.gain
        )
        // Stream directly from disk for long dry samples (> 30s) with no FX
        if (!hasFx && latest.trimmedDurationMs > 30_000L) {
            val clipFile = File(latest.clipWavPath)
            if (clipFile.exists()) {
                playbackEngine.playWavSliceStreaming(
                    wavFile = clipFile,
                    startMs = latest.safeTrimStartMs,
                    endMs = latest.safeTrimEndMs,
                    source = PlaybackSource.SAMPLE,
                    activeSampleId = latest.id,
                    loop = loop
                )
                return
            }
        }

        playbackPrepareJob = viewModelScope.launch {
            localState.update { it.copy(isPreparingPlayback = true, errorBanner = null) }
            runCatching { repository.renderSampleBuffer(latest) }
                .onSuccess { buffer ->
                    localState.update { it.copy(isPreparingPlayback = false) }
                    val dryDurationMs = if (latest.reverbMix > 0.005f) latest.effectiveDurationMs else null
                    playbackEngine.playBuffer(
                        buffer = buffer,
                        source = PlaybackSource.SAMPLE,
                        activeSampleId = latest.id,
                        loop = loop,
                        dryDurationMs = dryDurationMs
                    )
                }
                .onFailure { err ->
                    if (err !is CancellationException) {
                        localState.update {
                            it.copy(
                                isPreparingPlayback = false,
                                errorBanner = err.message ?: "Unable to play sample."
                            )
                        }
                    } else {
                        localState.update { it.copy(isPreparingPlayback = false) }
                    }
                }
        }
    }

    fun updateSample(sample: SampleClipEntity) {
        if (localState.value.sampleEditor.editingSampleId == sample.id) {
            updateEditingSampleDraft(sample)
        } else {
            viewModelScope.launch {
                repository.updateSample(sample)
            }
        }
    }

    fun deleteSample(sample: SampleClipEntity) {
        viewModelScope.launch {
            if (uiState.value.playback.activeSampleId == sample.id) {
                playbackPrepareJob?.cancel()
                playbackEngine.stop()
            }
            if (localState.value.sampleEditor.editingSampleId == sample.id) {
                editorFlushJob?.cancel()
                localState.update { it.copy(sampleEditor = SampleEditorViewState()) }
            }
            repository.deleteSample(sample)
            localState.update { it.copy(statusBanner = "Deleted sample \"${sample.name}\"") }
        }
    }

    // --- Sequencer Actions ---

    fun addSampleToSequence(sample: SampleClipEntity) {
        flushPendingSampleDraftNow()
        viewModelScope.launch {
            repository.appendSampleToSequence(sample.id)
            localState.update {
                it.copy(statusBanner = "Added \"${sample.name}\" to Sequence")
            }
        }
    }

    fun moveSequenceStep(stepId: Long, direction: Int) {
        viewModelScope.launch {
            repository.moveSequenceStep(stepId, direction)
        }
    }

    fun duplicateSequenceStep(step: SequenceStepEntity) {
        viewModelScope.launch {
            repository.duplicateSequenceStep(step)
        }
    }

    fun updateSequenceStep(step: SequenceStepEntity) {
        viewModelScope.launch {
            repository.updateSequenceStep(step)
        }
    }

    fun removeSequenceStep(stepId: Long) {
        viewModelScope.launch {
            repository.removeSequenceStep(stepId)
        }
    }

    fun clearSequence() {
        viewModelScope.launch {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            repository.clearSequence()
            localState.update { it.copy(isPreparingPlayback = false, statusBanner = "Cleared sequence timeline") }
        }
    }

    fun toggleLoopSequence() {
        localState.update { it.copy(loopSequence = !it.loopSequence) }
    }

    fun toggleSequencePlayback() {
        val current = uiState.value
        if (current.playback.isPlaying && current.playback.source == PlaybackSource.SEQUENCE) {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            localState.update { it.copy(isPreparingPlayback = false) }
            return
        }
        if (current.sequenceSteps.isEmpty()) return

        playbackPrepareJob?.cancel()
        playbackPrepareJob = viewModelScope.launch {
            localState.update { it.copy(isPreparingPlayback = true, errorBanner = null) }
            runCatching {
                repository.renderSequenceSegments(current.sequenceSteps, current.samplesById)
            }.onSuccess { segments ->
                localState.update { it.copy(isPreparingPlayback = false) }
                if (segments.isNotEmpty()) {
                    playbackEngine.playSequence(
                        steps = segments,
                        sampleRate = 44100,
                        loop = current.loopSequence
                    )
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    localState.update {
                        it.copy(
                            isPreparingPlayback = false,
                            errorBanner = err.message ?: "Sequence playback failed."
                        )
                    }
                } else {
                    localState.update { it.copy(isPreparingPlayback = false) }
                }
            }
        }
    }

    // --- High-Quality Export (Cancellable + Stage Feedback) ---

    fun openExportForSample(sample: SampleClipEntity) {
        val latest = flushPendingSampleDraftNow()?.takeIf { it.id == sample.id } ?: sample
        localState.update {
            it.copy(
                exportTarget = ExportTarget.SingleSample(latest),
                lastExportResult = null,
                exportStage = null,
                errorBanner = null
            )
        }
    }

    fun openExportForSequence() {
        flushPendingSampleDraftNow()
        localState.update {
            it.copy(
                exportTarget = ExportTarget.FullSequence,
                lastExportResult = null,
                exportStage = null,
                errorBanner = null
            )
        }
    }

    fun dismissExportSheet() {
        exportJob?.cancel()
        exportJob = null
        localState.update {
            it.copy(
                isExporting = false,
                exportStage = null,
                exportTarget = null,
                lastExportResult = null
            )
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        localState.update {
            it.copy(
                isExporting = false,
                exportStage = null,
                statusBanner = "Export cancelled"
            )
        }
    }

    fun performExport(config: ExportConfig) {
        val current = uiState.value
        val target = current.exportTarget ?: return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            playbackPrepareJob?.cancel()
            playbackEngine.stop()
            localState.update {
                it.copy(
                    isExporting = true,
                    exportStage = "Preparing export…",
                    errorBanner = null,
                    lastExportResult = null
                )
            }
            val updateStage: (String) -> Unit = { stage ->
                localState.update { it.copy(exportStage = stage) }
            }
            runCatching {
                when (target) {
                    is ExportTarget.SingleSample -> repository.exportSample(
                        sample = target.sample,
                        config = config,
                        onStageChange = updateStage
                    )
                    ExportTarget.FullSequence -> repository.exportSequence(
                        steps = current.sequenceSteps,
                        samplesById = current.samplesById,
                        config = config,
                        onStageChange = updateStage
                    )
                }
            }.onSuccess { result ->
                localState.update {
                    it.copy(
                        isExporting = false,
                        exportStage = null,
                        lastExportResult = result,
                        statusBanner = "Rendered ${result.file.name} (${result.format.badge})"
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) {
                    localState.update { it.copy(isExporting = false, exportStage = null) }
                } else {
                    localState.update {
                        it.copy(
                            isExporting = false,
                            exportStage = null,
                            errorBanner = err.message ?: "Export encoding failed."
                        )
                    }
                }
            }
        }
    }

    fun saveExportFileToUri(file: File, targetUri: Uri) {
        viewModelScope.launch {
            runCatching { repository.copyExportToUri(file, targetUri) }
                .onSuccess {
                    localState.update { it.copy(statusBanner = "Saved ${file.name} to chosen folder!") }
                }
                .onFailure { err ->
                    localState.update { it.copy(errorBanner = err.message ?: "Could not save file.") }
                }
        }
    }

    fun saveExportToMusicLibrary(file: File, format: ExportFormat) {
        viewModelScope.launch {
            val baseName = file.nameWithoutExtension
            runCatching { repository.saveExportToMusicLibrary(file, baseName, format) }
                .onSuccess { uri ->
                    if (uri != null) {
                        localState.update {
                            it.copy(statusBanner = "Saved to Music/Chop Shop Sushi/${file.name}")
                        }
                    } else {
                        localState.update {
                            it.copy(statusBanner = "Use 'Save As…' to choose a folder on this Android version.")
                        }
                    }
                }
                .onFailure { err ->
                    localState.update { it.copy(errorBanner = err.message ?: "Could not save to Music.") }
                }
        }
    }

    fun deleteExportRecord(record: ExportRecordEntity) {
        viewModelScope.launch {
            repository.deleteExportRecord(record)
        }
    }

    // --- 9-Pad Drum Machine Actions ---

    private fun observeAndPreloadDrumPads() {
        viewModelScope.launch {
            combine(repository.drumPads, repository.samples) { pads, samples ->
                pads to samples.associateBy { it.id }
            }.collect { (pads, samplesById) ->
                val slotsByIndex = pads.associateBy { it.padIndex }
                for (padIndex in 0..8) {
                    val sampleId = slotsByIndex[padIndex]?.sampleId
                    val sample = if (sampleId != null) samplesById[sampleId] else null
                    if (sample == null) {
                        padRenderJobs.remove(padIndex)?.cancel()
                        padBufferSignatures.remove(padIndex)
                        drumPadEngine.unloadPad(padIndex)
                        localState.update {
                            it.copy(
                                drumDeck = it.drumDeck.copy(
                                    loadingPadIndices = it.drumDeck.loadingPadIndices - padIndex,
                                    loadedPadIndices = it.drumDeck.loadedPadIndices - padIndex
                                )
                            )
                        }
                    } else {
                        val sig = sampleBufferSignature(sample)
                        if (padBufferSignatures[padIndex] != sig || !drumPadEngine.isPadLoaded(padIndex)) {
                            schedulePadBufferRender(padIndex, sample, sig)
                        }
                    }
                }
            }
        }
    }

    private fun sampleBufferSignature(s: SampleClipEntity): String =
        "${s.id}|${s.clipWavPath}|${s.safeTrimStartMs}|${s.safeTrimEndMs}|" +
            "${s.speed}|${s.speedMode}|${s.pitchSemitones}|${s.reverbMix}|" +
            "${s.reverbRoomSize}|${s.reverse}|${s.gain}|${s.fadeInMs}|${s.fadeOutMs}"

    private fun schedulePadBufferRender(padIndex: Int, sample: SampleClipEntity, signature: String) {
        padRenderJobs.remove(padIndex)?.cancel()
        localState.update {
            it.copy(
                drumDeck = it.drumDeck.copy(
                    loadingPadIndices = it.drumDeck.loadingPadIndices + padIndex
                )
            )
        }
        padRenderJobs[padIndex] = viewModelScope.launch {
            runCatching { repository.renderSampleBuffer(sample) }
                .onSuccess { rendered ->
                    drumPadEngine.loadPadBuffer(padIndex, rendered)
                    padBufferSignatures[padIndex] = signature
                    localState.update {
                        it.copy(
                            drumDeck = it.drumDeck.copy(
                                loadingPadIndices = it.drumDeck.loadingPadIndices - padIndex,
                                loadedPadIndices = it.drumDeck.loadedPadIndices + padIndex
                            )
                        )
                    }
                }
                .onFailure { err ->
                    if (err !is CancellationException) {
                        localState.update {
                            it.copy(
                                drumDeck = it.drumDeck.copy(
                                    loadingPadIndices = it.drumDeck.loadingPadIndices - padIndex,
                                    loadedPadIndices = it.drumDeck.loadedPadIndices - padIndex
                                )
                            )
                        }
                    }
                }
        }
    }

    fun triggerDrumPad(padIndex: Int, velocity: Float = 1.0f) {
        if (padIndex !in 0..8) return
        val current = uiState.value
        val slot = current.padSlot(padIndex)
        val sampleId = slot.sampleId
        val sample = if (sampleId != null) current.samplesById[sampleId] else null

        if (sample == null) {
            openPadConfig(padIndex)
            return
        }
        if (slot.muted) return

        val triggered = drumPadEngine.triggerPad(
            padIndex = padIndex,
            volume = slot.volume,
            velocity = velocity,
            chokeGroup = slot.chokeGroup
        )
        localState.update { state ->
            val prevCount = state.drumDeck.padHitCounters[padIndex] ?: 0
            state.copy(
                drumDeck = state.drumDeck.copy(
                    padHitCounters = state.drumDeck.padHitCounters + (padIndex to (prevCount + 1))
                )
            )
        }

        if (!triggered) {
            // Buffer still priming; render and fire immediately on completion
            viewModelScope.launch {
                runCatching { repository.renderSampleBuffer(sample) }
                    .onSuccess { rendered ->
                        drumPadEngine.loadPadBuffer(padIndex, rendered)
                        padBufferSignatures[padIndex] = sampleBufferSignature(sample)
                        drumPadEngine.triggerPad(
                            padIndex = padIndex,
                            volume = slot.volume,
                            velocity = velocity,
                            chokeGroup = slot.chokeGroup
                        )
                        localState.update {
                            it.copy(
                                drumDeck = it.drumDeck.copy(
                                    loadingPadIndices = it.drumDeck.loadingPadIndices - padIndex,
                                    loadedPadIndices = it.drumDeck.loadedPadIndices + padIndex
                                )
                            )
                        }
                    }
            }
        }

        if (current.drumDeck.recordToSequence) {
            viewModelScope.launch {
                repository.appendSampleToSequence(sample.id)
            }
        }
    }

    fun stopAllDrumPads() {
        drumPadEngine.stopAllVoices()
    }

    fun setDrumMasterVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1.4f)
        drumPadEngine.setMasterVolume(clamped)
        localState.update {
            it.copy(drumDeck = it.drumDeck.copy(masterVolume = clamped))
        }
    }

    fun toggleDrumRecordToSequence() {
        localState.update { state ->
            val next = !state.drumDeck.recordToSequence
            state.copy(
                drumDeck = state.drumDeck.copy(recordToSequence = next),
                statusBanner = if (next) "REC SEQ armed — pad hits append to Sequencer" else "REC SEQ disarmed"
            )
        }
    }

    fun openPadConfig(padIndex: Int) {
        if (padIndex !in 0..8) return
        localState.update {
            it.copy(drumDeck = it.drumDeck.copy(configuringPadIndex = padIndex))
        }
    }

    fun dismissPadConfig() {
        localState.update {
            it.copy(drumDeck = it.drumDeck.copy(configuringPadIndex = null))
        }
    }

    fun assignSampleToPad(padIndex: Int, sampleId: Long) {
        val existing = uiState.value.drumPadSlotsByIndex[padIndex]
        val sampleName = uiState.value.samplesById[sampleId]?.name
        viewModelScope.launch {
            repository.assignSampleToPad(padIndex, sampleId, existing)
            localState.update {
                it.copy(
                    statusBanner = if (sampleName != null) {
                        "Loaded \"$sampleName\" onto Pad P${padIndex + 1}"
                    } else {
                        "Updated Pad P${padIndex + 1}"
                    }
                )
            }
        }
    }

    fun updateDrumPadSlot(slot: DrumPadSlotEntity) {
        viewModelScope.launch {
            repository.updateDrumPad(slot)
        }
    }

    fun clearDrumPad(padIndex: Int) {
        viewModelScope.launch {
            drumPadEngine.unloadPad(padIndex)
            repository.clearDrumPad(padIndex)
            localState.update {
                it.copy(statusBanner = "Cleared Pad P${padIndex + 1}")
            }
        }
    }

    fun clearAllDrumPads() {
        viewModelScope.launch {
            drumPadEngine.stopAllVoices()
            for (i in 0..8) drumPadEngine.unloadPad(i)
            repository.clearAllDrumPads()
            localState.update {
                it.copy(statusBanner = "Cleared all 9 drum pads")
            }
        }
    }

    fun importAudioFileToPad(uri: Uri, padIndex: Int) {
        if (padIndex !in 0..8) return
        viewModelScope.launch {
            localState.update {
                it.copy(
                    drumDeck = it.drumDeck.copy(
                        loadingPadIndices = it.drumDeck.loadingPadIndices + padIndex,
                        configuringPadIndex = null
                    ),
                    errorBanner = null
                )
            }
            runCatching { repository.importAudioDirectlyToPad(uri, padIndex) }
                .onSuccess { sample ->
                    localState.update {
                        it.copy(
                            statusBanner = "Imported \"${sample.name}\" directly to Pad P${padIndex + 1}"
                        )
                    }
                }
                .onFailure { err ->
                    localState.update {
                        it.copy(
                            drumDeck = it.drumDeck.copy(
                                loadingPadIndices = it.drumDeck.loadingPadIndices - padIndex
                            ),
                            errorBanner = err.message ?: "Unable to import audio to pad."
                        )
                    }
                }
        }
    }

    fun loadStudio808Kit() {
        viewModelScope.launch {
            localState.update {
                it.copy(
                    drumDeck = it.drumDeck.copy(isLoadingKit = true),
                    errorBanner = null
                )
            }
            runCatching { repository.loadStudio808DrumKit() }
                .onSuccess {
                    localState.update {
                        it.copy(
                            drumDeck = it.drumDeck.copy(isLoadingKit = false),
                            statusBanner = "Loaded 9-Pad 808 Studio Drum Kit — tap pads to jam!"
                        )
                    }
                }
                .onFailure { err ->
                    localState.update {
                        it.copy(
                            drumDeck = it.drumDeck.copy(isLoadingKit = false),
                            errorBanner = err.message ?: "Could not synthesize 808 kit."
                        )
                    }
                }
        }
    }

    fun autoFillPadsFromBank() {
        val bank = uiState.value.samples
        if (bank.isEmpty()) {
            localState.update {
                it.copy(statusBanner = "Cut samples in Slicer or load the 808 Kit first")
            }
            return
        }
        viewModelScope.launch {
            repository.autoFillDrumPads(bank)
            val filled = bank.size.coerceAtMost(9)
            localState.update {
                it.copy(statusBanner = "Loaded $filled sample(s) from Sample Bank onto pads")
            }
        }
    }

    fun stopAllPlayback() {
        playbackEngine.stop()
        drumPadEngine.stopAllVoices()
    }

    override fun onCleared() {
        super.onCleared()
        playbackEngine.release()
        drumPadEngine.release()
    }
}
