package com.example.data

import android.content.Context
import android.net.Uri
import com.example.audio.AudioDecoderEngine
import com.example.audio.AudioDspProcessor
import com.example.audio.AudioExportEngine
import com.example.audio.DrumKitSynthesizer
import com.example.audio.DrumPadAudioEngine
import com.example.audio.ExportConfig
import com.example.audio.ExportFormat
import com.example.audio.ExportResult
import com.example.audio.PcmAudioBuffer
import com.example.audio.SequenceRenderSegment
import com.example.audio.SpeedMode
import com.example.audio.WavIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext

class StudioRepository(
    private val context: Context,
    private val dao: StudioDao,
    private val decoder: AudioDecoderEngine,
    private val exporter: AudioExportEngine
) {
    val tracks: Flow<List<AudioTrackEntity>> = dao.observeAllTracks()
    val samples: Flow<List<SampleClipEntity>> = dao.observeAllSamples()
    val sequenceSteps: Flow<List<SequenceStepEntity>> = dao.observeAllSequenceSteps()
    val exportRecords: Flow<List<ExportRecordEntity>> = dao.observeExportRecords()
    val drumPads: Flow<List<DrumPadSlotEntity>> = dao.observeAllDrumPads()

    private val samplesDir: File
        get() = File(context.filesDir, "samples").apply { mkdirs() }

    suspend fun importTrackFromUri(uri: Uri): AudioTrackEntity {
        val decoded = decoder.importFromUri(uri)
        val entity = AudioTrackEntity(
            title = decoded.title,
            sourceFormat = decoded.sourceFormat,
            workingWavPath = decoded.workingWavPath,
            sampleRate = decoded.sampleRate,
            channels = decoded.channels,
            durationMs = decoded.durationMs,
            waveformPeaksCsv = encodePeaksCsv(decoded.waveformPeaks)
        )
        val id = dao.insertTrack(entity)
        return entity.copy(id = id)
    }

    suspend fun loadDemoBeat(): AudioTrackEntity {
        val decoded = decoder.createDemoStudioTrack()
        val entity = AudioTrackEntity(
            title = decoded.title,
            sourceFormat = decoded.sourceFormat,
            workingWavPath = decoded.workingWavPath,
            sampleRate = decoded.sampleRate,
            channels = decoded.channels,
            durationMs = decoded.durationMs,
            waveformPeaksCsv = encodePeaksCsv(decoded.waveformPeaks)
        )
        val id = dao.insertTrack(entity)
        return entity.copy(id = id)
    }

    suspend fun deleteTrack(track: AudioTrackEntity) {
        withContext(Dispatchers.IO) {
            runCatching { File(track.workingWavPath).delete() }
        }
        dao.deleteTrackById(track.id)
    }

    /**
     * Cuts a sample-accurate slice [startMs, endMs] from a source track using chunked streaming I/O
     * (no full-slice float array in RAM), persists it as a self-contained PCM WAV clip in internal
     * storage, and saves its Room record (including active FX).
     */
    suspend fun cutSampleFromTrack(
        track: AudioTrackEntity,
        name: String,
        startMs: Long,
        endMs: Long,
        speed: Float,
        speedMode: SpeedMode,
        pitchSemitones: Float = 0f,
        reverbMix: Float = 0f,
        reverbRoomSize: Float = 0.55f,
        reverse: Boolean = false,
        accentColorIndex: Int
    ): SampleClipEntity = withContext(Dispatchers.IO) {
        val sourceFile = File(track.workingWavPath)
        require(sourceFile.exists()) { "Source audio file is missing." }

        val clampedStart = startMs.coerceIn(0L, (track.durationMs - 20L).coerceAtLeast(0L))
        val clampedEnd = endMs.coerceIn(clampedStart + 20L, track.durationMs)
        val clipFile = File(samplesDir, "clip_${UUID.randomUUID()}.wav")

        try {
            val clipHeader = WavIo.streamCopyPcmSliceToWav(
                srcFile = sourceFile,
                dstFile = clipFile,
                startMs = clampedStart,
                endMs = clampedEnd
            )
            val peaks = WavIo.computeWaveformPeaksFromWav(clipFile, numBins = 240)
            val origDur = clipHeader.durationMs.coerceAtLeast(20L)

            val entity = SampleClipEntity(
                trackId = track.id,
                name = name.trim().ifBlank { "Chop" },
                clipWavPath = clipFile.absolutePath,
                startMs = clampedStart,
                endMs = clampedEnd,
                originalDurationMs = origDur,
                trimStartMs = 0L,
                trimEndMs = origDur,
                speed = speed.coerceIn(0.25f, 3.0f),
                speedMode = speedMode.storageKey,
                pitchSemitones = pitchSemitones.coerceIn(-12f, 12f),
                reverbMix = reverbMix.coerceIn(0f, 1f),
                reverbRoomSize = reverbRoomSize.coerceIn(0.15f, 0.95f),
                reverse = reverse,
                accentColorIndex = accentColorIndex,
                waveformPeaksCsv = encodePeaksCsv(peaks)
            )
            val id = dao.insertSample(entity)
            entity.copy(id = id)
        } catch (t: Throwable) {
            runCatching { if (clipFile.exists()) clipFile.delete() }
            throw t
        }
    }

    suspend fun updateSample(sample: SampleClipEntity) {
        dao.updateSample(sample)
    }

    suspend fun deleteSample(sample: SampleClipEntity) {
        dao.deleteSampleAndStepsAtomic(sample.id)
        withContext(Dispatchers.IO) {
            runCatching { File(sample.clipWavPath).delete() }
        }
    }

    /**
     * Loads a sample's precision-trimmed slice [trimStartMs, trimEndMs] and applies all DSP FX
     * (reverse, speed, speedMode, pitchSemitones, reverb, gain, and fades).
     */
    suspend fun renderSampleBuffer(
        sample: SampleClipEntity,
        speedOverride: Float? = null
    ): PcmAudioBuffer = withContext(Dispatchers.IO) {
        val clipFile = File(sample.clipWavPath)
        require(clipFile.exists()) { "Sample audio file missing." }
        val trimStart = sample.safeTrimStartMs
        val trimEnd = sample.safeTrimEndMs
        val effectiveSpeed = (speedOverride ?: sample.speed).coerceIn(0.25f, 3.0f)
        val hasFx = AudioDspProcessor.hasActiveFx(
            speed = effectiveSpeed,
            pitchSemitones = sample.pitchSemitones,
            reverbMix = sample.reverbMix,
            reverse = sample.reverse,
            gain = sample.gain
        )
        if (hasFx) {
            AudioDspProcessor.validateFxDuration(trimEnd - trimStart)
        }
        val raw = WavIo.readPcmSliceAsFloat(clipFile, trimStart, trimEnd)
        AudioDspProcessor.processSample(
            buffer = raw,
            speed = effectiveSpeed,
            speedMode = sample.resolvedSpeedMode,
            pitchSemitones = sample.pitchSemitones,
            reverbMix = sample.reverbMix,
            reverbRoomSize = sample.reverbRoomSize,
            reverse = sample.reverse,
            gain = sample.gain,
            fadeInMs = sample.fadeInMs,
            fadeOutMs = sample.fadeOutMs
        )
    }

    suspend fun renderTrackSelectionBuffer(
        track: AudioTrackEntity,
        startMs: Long,
        endMs: Long,
        speed: Float,
        speedMode: SpeedMode,
        pitchSemitones: Float = 0f,
        reverbMix: Float = 0f,
        reverbRoomSize: Float = 0.55f,
        reverse: Boolean = false
    ): PcmAudioBuffer = withContext(Dispatchers.IO) {
        val hasFx = AudioDspProcessor.hasActiveFx(
            speed = speed,
            pitchSemitones = pitchSemitones,
            reverbMix = reverbMix,
            reverse = reverse
        )
        if (hasFx) {
            AudioDspProcessor.validateFxDuration((endMs - startMs).coerceAtLeast(0L))
        }
        val file = File(track.workingWavPath)
        val raw = WavIo.readPcmSliceAsFloat(file, startMs, endMs)
        AudioDspProcessor.processSample(
            buffer = raw,
            speed = speed.coerceIn(0.25f, 3.0f),
            speedMode = speedMode,
            pitchSemitones = pitchSemitones,
            reverbMix = reverbMix,
            reverbRoomSize = reverbRoomSize,
            reverse = reverse,
            gain = 1.0f,
            fadeInMs = 5,
            fadeOutMs = 8
        )
    }

    suspend fun computeRegionWaveformPeaks(
        wavPath: String,
        startMs: Long,
        endMs: Long,
        numBins: Int = 140
    ): List<Float> = withContext(Dispatchers.IO) {
        WavIo.computeRegionWaveformPeaksFromWav(File(wavPath), startMs, endMs, numBins)
    }

    // --- Sequence Management (Atomic Room Transactions) ---

    suspend fun appendSampleToSequence(sampleId: Long) {
        dao.appendStepAtomic(sampleId)
    }

    suspend fun duplicateSequenceStep(step: SequenceStepEntity) {
        dao.duplicateStepAtomic(step.id)
    }

    suspend fun moveSequenceStep(stepId: Long, direction: Int) {
        dao.moveStepAtomic(stepId, direction)
    }

    suspend fun updateSequenceStep(step: SequenceStepEntity) {
        dao.updateSequenceStep(step)
    }

    suspend fun removeSequenceStep(stepId: Long) {
        dao.removeStepAndReindexAtomic(stepId)
    }

    suspend fun clearSequence() {
        dao.clearSequence()
    }

    // --- 9-Pad Drum Machine Kit Management ---

    suspend fun assignSampleToPad(
        padIndex: Int,
        sampleId: Long,
        existingSlot: DrumPadSlotEntity? = null
    ) {
        require(padIndex in 0..8) { "Pad index out of range: $padIndex" }
        val slot = existingSlot?.copy(sampleId = sampleId, muted = false)
            ?: DrumPadSlotEntity(padIndex = padIndex, sampleId = sampleId)
        dao.upsertDrumPad(slot)
    }

    suspend fun updateDrumPad(slot: DrumPadSlotEntity) {
        require(slot.padIndex in 0..8) { "Pad index out of range: ${slot.padIndex}" }
        dao.upsertDrumPad(
            slot.copy(
                volume = slot.volume.coerceIn(0f, 1.5f),
                chokeGroup = slot.chokeGroup.coerceIn(0, 2)
            )
        )
    }

    suspend fun clearDrumPad(padIndex: Int) {
        if (padIndex !in 0..8) return
        dao.upsertDrumPad(DrumPadSlotEntity(padIndex = padIndex, sampleId = null))
    }

    suspend fun clearAllDrumPads() {
        dao.clearAllDrumPads()
    }

    suspend fun autoFillDrumPads(samples: List<SampleClipEntity>) {
        if (samples.isEmpty()) return
        val existingByIndex = dao.getAllDrumPadsOnce().associateBy { it.padIndex }
        val updated = (0..8).mapNotNull { padIdx ->
            val sample = samples.getOrNull(padIdx) ?: return@mapNotNull null
            val existing = existingByIndex[padIdx]
            (existing ?: DrumPadSlotEntity(padIndex = padIdx)).copy(
                sampleId = sample.id,
                muted = false
            )
        }
        if (updated.isNotEmpty()) {
            dao.upsertDrumPads(updated)
        }
    }

    /**
     * Imports any audio file (MP3, MP4/M4A, WAV, FLAC) directly into the Sample Bank and loads it
     * onto [padIndex] as a ready-to-play one-shot (capped to 30 seconds for safe polyphonic RAM).
     */
    suspend fun importAudioDirectlyToPad(
        uri: Uri,
        padIndex: Int,
        accentColorIndex: Int = padIndex
    ): SampleClipEntity = withContext(Dispatchers.IO) {
        require(padIndex in 0..8) { "Pad index out of range: $padIndex" }
        val decoded = decoder.importFromUri(uri)
        val workingFile = File(decoded.workingWavPath)
        val clipFile = File(samplesDir, "pad_import_${UUID.randomUUID()}.wav")
        try {
            val cappedEndMs = decoded.durationMs
                .coerceAtMost(DrumPadAudioEngine.MAX_PAD_DURATION_MS)
                .coerceAtLeast(20L)
            val clipHeader = WavIo.streamCopyPcmSliceToWav(
                srcFile = workingFile,
                dstFile = clipFile,
                startMs = 0L,
                endMs = cappedEndMs
            )
            val peaks = WavIo.computeWaveformPeaksFromWav(clipFile, numBins = 200)
            val origDur = clipHeader.durationMs.coerceAtLeast(20L)
            val sampleEntity = SampleClipEntity(
                trackId = 0L,
                name = decoded.title.take(28).ifBlank { "Pad ${padIndex + 1}" },
                clipWavPath = clipFile.absolutePath,
                startMs = 0L,
                endMs = origDur,
                originalDurationMs = origDur,
                trimStartMs = 0L,
                trimEndMs = origDur,
                accentColorIndex = accentColorIndex,
                waveformPeaksCsv = encodePeaksCsv(peaks)
            )
            val newId = dao.insertSample(sampleEntity)
            val savedSample = sampleEntity.copy(id = newId)
            val existing = dao.getAllDrumPadsOnce().firstOrNull { it.padIndex == padIndex }
            dao.upsertDrumPad(
                (existing ?: DrumPadSlotEntity(padIndex = padIndex)).copy(
                    sampleId = newId,
                    muted = false
                )
            )
            savedSample
        } catch (t: Throwable) {
            runCatching { if (clipFile.exists()) clipFile.delete() }
            throw t
        } finally {
            runCatching { if (workingFile.exists()) workingFile.delete() }
        }
    }

    /**
     * Synthesizes a 9-pad studio 808 drum kit into internal WAV sample clips and assigns all 9 pads.
     */
    suspend fun loadStudio808DrumKit(): List<Pair<Int, SampleClipEntity>> = withContext(Dispatchers.IO) {
        val synthPads = DrumKitSynthesizer.synthesizeStudio808Kit(samplesDir)
        val created = ArrayList<Pair<Int, SampleClipEntity>>(synthPads.size)
        val slots = ArrayList<DrumPadSlotEntity>(synthPads.size)

        for (pad in synthPads) {
            val entity = SampleClipEntity(
                trackId = 0L,
                name = pad.name,
                clipWavPath = pad.wavFile.absolutePath,
                startMs = 0L,
                endMs = pad.durationMs,
                originalDurationMs = pad.durationMs,
                trimStartMs = 0L,
                trimEndMs = pad.durationMs,
                accentColorIndex = pad.accentColorIndex,
                waveformPeaksCsv = encodePeaksCsv(pad.peaks)
            )
            val id = dao.insertSample(entity)
            created.add(pad.padIndex to entity.copy(id = id))
            slots.add(
                DrumPadSlotEntity(
                    padIndex = pad.padIndex,
                    sampleId = id,
                    volume = 1.0f,
                    chokeGroup = pad.chokeGroup,
                    muted = false
                )
            )
        }
        dao.upsertDrumPads(slots)
        created
    }

    suspend fun renderSequenceSegments(
        steps: List<SequenceStepEntity>,
        samplesById: Map<Long, SampleClipEntity>,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<SequenceRenderSegment> = withContext(Dispatchers.IO) {
        val total = steps.size.coerceAtLeast(1)
        steps.mapIndexedNotNull { idx, step ->
            coroutineContext.ensureActive()
            onProgress(idx + 1, total)
            val sample = samplesById[step.sampleId] ?: return@mapIndexedNotNull null
            val rendered = renderSampleBuffer(sample, speedOverride = step.speedOverride)
            SequenceRenderSegment(
                buffer = rendered,
                repeatCount = step.repeatCount,
                gapMs = step.gapMs
            )
        }
    }

    // --- High-Quality Export ---

    suspend fun exportSample(
        sample: SampleClipEntity,
        config: ExportConfig,
        onStageChange: (String) -> Unit = {}
    ): ExportResult {
        onStageChange("Processing sample DSP…")
        val processed = renderSampleBuffer(sample)
        val result = exporter.exportBuffer(processed, config, onStageChange = onStageChange)
        dao.insertExportRecord(
            ExportRecordEntity(
                fileName = result.file.name,
                filePath = result.file.absolutePath,
                formatBadge = config.format.badge,
                mimeType = config.format.mimeType,
                sizeBytes = result.sizeBytes,
                durationMs = result.durationMs,
                sampleRate = result.sampleRate
            )
        )
        return result
    }

    suspend fun exportSequence(
        steps: List<SequenceStepEntity>,
        samplesById: Map<Long, SampleClipEntity>,
        config: ExportConfig,
        onStageChange: (String) -> Unit = {}
    ): ExportResult {
        onStageChange("Rendering sequence steps…")
        val segments = renderSequenceSegments(steps, samplesById) { current, total ->
            onStageChange("Processing step $current of $total…")
        }
        require(segments.isNotEmpty()) { "Sequence has no playable samples." }
        onStageChange("Stitching timeline mix…")
        val stitched = AudioDspProcessor.stitchSequence(
            segments = segments,
            targetSampleRate = config.targetSampleRate,
            targetChannels = 2
        )
        val result = exporter.exportBuffer(stitched, config, onStageChange = onStageChange)
        dao.insertExportRecord(
            ExportRecordEntity(
                fileName = result.file.name,
                filePath = result.file.absolutePath,
                formatBadge = config.format.badge,
                mimeType = config.format.mimeType,
                sizeBytes = result.sizeBytes,
                durationMs = result.durationMs,
                sampleRate = result.sampleRate
            )
        )
        return result
    }

    suspend fun copyExportToUri(file: File, targetUri: Uri) {
        exporter.copyToUri(file, targetUri)
    }

    suspend fun saveExportToMusicLibrary(file: File, baseName: String, format: ExportFormat): Uri? {
        return exporter.saveToMusicLibrary(file, baseName, format)
    }

    suspend fun deleteExportRecord(record: ExportRecordEntity) {
        withContext(Dispatchers.IO) {
            runCatching { File(record.filePath).delete() }
        }
        dao.deleteExportRecord(record.id)
    }
}
