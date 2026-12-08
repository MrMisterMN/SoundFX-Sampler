package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min
import kotlin.math.roundToInt

enum class PlaybackSource {
    NONE, SLICER, SAMPLE, SEQUENCE
}

data class PlaybackState(
    val isPlaying: Boolean = false,
    val source: PlaybackSource = PlaybackSource.NONE,
    val activeSampleId: Long? = null,
    val activeSequenceStepIndex: Int? = null,
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val totalDurationMs: Long = 0L
)

class AudioPlaybackEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun stop() {
        playJob?.cancel()
        playJob = null
        _state.value = PlaybackState()
    }

    /**
     * Streams a dry [startMs, endMs] selection directly from a 16-bit working WAV file on disk
     * in small chunks (~8 KB RAM), allowing instant playback of 3–10 minute songs with zero OOM risk.
     */
    fun playWavSliceStreaming(
        wavFile: File,
        startMs: Long,
        endMs: Long,
        source: PlaybackSource,
        activeSampleId: Long? = null,
        loop: Boolean = false
    ) {
        stop()
        if (!wavFile.exists()) return

        playJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val header = WavIo.readWavHeader(wavFile)
                val totalFileFrames = header.frameCount
                val startFrame = ((startMs * header.sampleRate) / 1000L).coerceIn(0L, totalFileFrames)
                val endFrame = ((endMs * header.sampleRate) / 1000L).coerceIn(startFrame, totalFileFrames)
                val sliceFrames = (endFrame - startFrame).coerceAtLeast(0L)
                if (sliceFrames <= 0L) return@launch

                val sr = header.sampleRate
                val ch = header.channels.coerceIn(1, 2)
                val totalDurationMs = ((sliceFrames * 1000L) / sr).coerceAtLeast(1L)
                track = buildAudioTrack(sr, ch)

                val chunkFrames = 2048
                val rawBuf = ByteArray(chunkFrames * header.bytesPerFrame)
                val floatBuf = FloatArray(chunkFrames * header.channels)
                val shortBuf = ShortArray(chunkFrames * ch)
                val startByteOffset = header.dataOffset + startFrame * header.bytesPerFrame

                track.play()
                var totalFramesSubmitted = 0L

                RandomAccessFile(wavFile, "r").use { raf ->
                    do {
                        raf.seek(startByteOffset)
                        var remainingFrames = sliceFrames
                        while (isActive && remainingFrames > 0L) {
                            val framesWant = min(chunkFrames.toLong(), remainingFrames).toInt()
                            val bytesWant = framesWant * header.bytesPerFrame
                            var got = 0
                            while (got < bytesWant) {
                                val r = raf.read(rawBuf, got, bytesWant - got)
                                if (r <= 0) break
                                got += r
                            }
                            val framesRead = got / header.bytesPerFrame
                            if (framesRead <= 0) break
                            remainingFrames -= framesRead

                            val writtenSamples: Int = if (header.audioFormat == 1 && header.bitsPerSample == 16 && header.channels == ch) {
                                val sampleCount = framesRead * ch
                                for (i in 0 until sampleCount) {
                                    val lo = rawBuf[i * 2].toInt() and 0xFF
                                    val hi = rawBuf[i * 2 + 1].toInt()
                                    shortBuf[i] = ((hi shl 8) or lo).toShort()
                                }
                                track.write(shortBuf, 0, sampleCount)
                            } else {
                                WavIo.decodeRawBytesToFloat(
                                    raw = rawBuf,
                                    byteLength = framesRead * header.bytesPerFrame,
                                    audioFormat = header.audioFormat,
                                    bitsPerSample = header.bitsPerSample,
                                    out = floatBuf
                                )
                                val sampleCount = framesRead * ch
                                if (header.channels == ch) {
                                    for (i in 0 until sampleCount) {
                                        shortBuf[i] = floatToPcm16(floatBuf[i])
                                    }
                                } else {
                                    for (f in 0 until framesRead) {
                                        val (l, r) = WavIo.downmixFrameToStereo(floatBuf, f * header.channels, header.channels)
                                        shortBuf[f * 2] = floatToPcm16(l)
                                        if (ch == 2) shortBuf[f * 2 + 1] = floatToPcm16(r)
                                    }
                                }
                                track.write(shortBuf, 0, sampleCount)
                            }

                            if (writtenSamples <= 0) break
                            totalFramesSubmitted += writtenSamples / ch
                            emitHardwareProgress(
                                track = track,
                                totalFramesSubmitted = totalFramesSubmitted,
                                cycleFrames = sliceFrames,
                                dryFrames = sliceFrames,
                                sampleRate = sr,
                                totalDurationMs = totalDurationMs,
                                source = source,
                                activeSampleId = activeSampleId,
                                loop = loop
                            )
                        }
                    } while (isActive && loop)
                }

                if (isActive && !loop) {
                    drainHardwareBuffer(
                        track = track,
                        targetFrames = totalFramesSubmitted,
                        sampleRate = sr
                    ) { headFrames ->
                        val frac = (headFrames.toFloat() / sliceFrames.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        _state.value = PlaybackState(
                            isPlaying = true,
                            source = source,
                            activeSampleId = activeSampleId,
                            progress = frac,
                            positionMs = (frac * totalDurationMs).toLong(),
                            totalDurationMs = totalDurationMs
                        )
                    }
                }
            } finally {
                releaseTrackQuietly(track)
                _state.value = PlaybackState()
            }
        }
    }

    /**
     * Plays a rendered PcmAudioBuffer using chunked float-to-short conversion (~8 KB temp buffer),
     * hardware playback-head progress tracking, optional dry-duration playhead mapping (for Reverb),
     * and clean tail draining so short samples are never clipped at the end.
     */
    fun playBuffer(
        buffer: PcmAudioBuffer,
        source: PlaybackSource,
        activeSampleId: Long? = null,
        loop: Boolean = false,
        dryDurationMs: Long? = null
    ) {
        stop()
        if (buffer.frameCount <= 0) return

        playJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val sr = buffer.sampleRate
                val ch = buffer.channels.coerceIn(1, 2)
                track = buildAudioTrack(sr, ch)

                val totalFrames = buffer.frameCount.toLong()
                val totalDurationMs = buffer.durationMs.coerceAtLeast(1L)
                val dryFrames = dryDurationMs?.let { ((it * sr) / 1000L).coerceIn(1L, totalFrames) } ?: totalFrames
                val chunkSamples = 2048 * ch
                val shortChunk = ShortArray(chunkSamples)

                track.play()
                var totalFramesSubmitted = 0L

                do {
                    var offset = 0
                    while (isActive && offset < buffer.samples.size) {
                        val count = min(chunkSamples, buffer.samples.size - offset)
                        for (i in 0 until count) {
                            shortChunk[i] = floatToPcm16(buffer.samples[offset + i])
                        }
                        val written = track.write(shortChunk, 0, count)
                        if (written <= 0) break
                        offset += written
                        totalFramesSubmitted += written / ch

                        emitHardwareProgress(
                            track = track,
                            totalFramesSubmitted = totalFramesSubmitted,
                            cycleFrames = totalFrames,
                            dryFrames = dryFrames,
                            sampleRate = sr,
                            totalDurationMs = totalDurationMs,
                            source = source,
                            activeSampleId = activeSampleId,
                            loop = loop
                        )
                    }
                } while (isActive && loop)

                if (isActive && !loop) {
                    drainHardwareBuffer(
                        track = track,
                        targetFrames = totalFramesSubmitted,
                        sampleRate = sr
                    ) { headFrames ->
                        val frac = (headFrames.toFloat() / dryFrames.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        val posMs = ((headFrames * 1000L) / sr).coerceAtMost(totalDurationMs)
                        _state.value = PlaybackState(
                            isPlaying = true,
                            source = source,
                            activeSampleId = activeSampleId,
                            progress = frac,
                            positionMs = posMs,
                            totalDurationMs = totalDurationMs
                        )
                    }
                }
            } finally {
                releaseTrackQuietly(track)
                _state.value = PlaybackState()
            }
        }
    }

    /**
     * Plays a sequence of prepared step buffers in order using chunked streaming, hardware
     * playback-head step synchronization, and clean tail draining.
     */
    fun playSequence(
        steps: List<SequenceRenderSegment>,
        sampleRate: Int = 44100,
        loop: Boolean = false
    ) {
        stop()
        if (steps.isEmpty()) return

        playJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val prepared = steps.map { seg ->
                    val rateMatched = AudioDspProcessor.resampleToRate(seg.buffer, sampleRate)
                    val stereo = AudioDspProcessor.ensureChannels(rateMatched, 2)
                    seg.copy(buffer = stereo)
                }

                // Compute cumulative frame boundaries per step so hardware head maps to active step
                val stepStartFrames = LongArray(prepared.size)
                val stepEndFrames = LongArray(prepared.size)
                var cumulativeFrames = 0L
                for (i in prepared.indices) {
                    val seg = prepared[i]
                    val gapFrames = ((seg.gapMs.coerceAtLeast(0) * sampleRate) / 1000L)
                    val singleFrames = seg.buffer.frameCount.toLong() + gapFrames
                    val repeats = seg.repeatCount.coerceIn(1, 8)
                    stepStartFrames[i] = cumulativeFrames
                    cumulativeFrames += singleFrames * repeats
                    stepEndFrames[i] = cumulativeFrames
                }
                val totalCycleFrames = cumulativeFrames.coerceAtLeast(1L)
                val totalDurationMs = ((totalCycleFrames * 1000L) / sampleRate).coerceAtLeast(1L)

                track = buildAudioTrack(sampleRate, 2)
                track.play()

                val chunkSamples = 2048 * 2
                val shortChunk = ShortArray(chunkSamples)
                val silenceChunk = ShortArray(chunkSamples)
                var totalFramesSubmitted = 0L

                fun publishSequenceHead(headFramesRaw: Long) {
                    val cycleHead = if (loop) headFramesRaw % totalCycleFrames else headFramesRaw.coerceAtMost(totalCycleFrames)
                    var activeStep = prepared.lastIndex
                    for (i in prepared.indices) {
                        if (cycleHead < stepEndFrames[i]) {
                            activeStep = i
                            break
                        }
                    }
                    val currentMs = ((cycleHead * 1000L) / sampleRate).coerceAtMost(totalDurationMs)
                    _state.value = PlaybackState(
                        isPlaying = true,
                        source = PlaybackSource.SEQUENCE,
                        activeSequenceStepIndex = activeStep,
                        progress = (cycleHead.toFloat() / totalCycleFrames.toFloat()).coerceIn(0f, 1f),
                        positionMs = currentMs,
                        totalDurationMs = totalDurationMs
                    )
                }

                do {
                    for (stepIdx in prepared.indices) {
                        if (!isActive) break
                        val seg = prepared[stepIdx]
                        val repeats = seg.repeatCount.coerceIn(1, 8)
                        val gapSamples = ((seg.gapMs.coerceAtLeast(0) * sampleRate) / 1000L).toInt() * 2
                        val srcSamples = seg.buffer.samples

                        for (r in 0 until repeats) {
                            if (!isActive) break
                            var offset = 0
                            while (isActive && offset < srcSamples.size) {
                                val count = min(chunkSamples, srcSamples.size - offset)
                                for (i in 0 until count) {
                                    shortChunk[i] = floatToPcm16(srcSamples[offset + i])
                                }
                                val written = track.write(shortChunk, 0, count)
                                if (written <= 0) break
                                offset += written
                                totalFramesSubmitted += written / 2
                                val head = getPlaybackHeadFrames(track, totalFramesSubmitted)
                                publishSequenceHead(head)
                            }
                            var gapRem = gapSamples
                            while (isActive && gapRem > 0) {
                                val count = min(chunkSamples, gapRem)
                                val written = track.write(silenceChunk, 0, count)
                                if (written <= 0) break
                                gapRem -= written
                                totalFramesSubmitted += written / 2
                                val head = getPlaybackHeadFrames(track, totalFramesSubmitted)
                                publishSequenceHead(head)
                            }
                        }
                    }
                } while (isActive && loop)

                if (isActive && !loop) {
                    drainHardwareBuffer(
                        track = track,
                        targetFrames = totalFramesSubmitted,
                        sampleRate = sampleRate
                    ) { headFrames ->
                        publishSequenceHead(headFrames)
                    }
                }
            } finally {
                releaseTrackQuietly(track)
                _state.value = PlaybackState()
            }
        }
    }

    fun release() {
        stop()
    }

    private fun buildAudioTrack(sampleRate: Int, channels: Int): AudioTrack {
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBufBytes = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(4096)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setBufferSizeInBytes(minBufBytes * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun floatToPcm16(sample: Float): Short =
        (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()

    private fun getPlaybackHeadFrames(track: AudioTrack, fallbackSubmittedFrames: Long): Long {
        val rawHead = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        return if (rawHead > 0L) min(rawHead, fallbackSubmittedFrames) else fallbackSubmittedFrames
    }

    private fun emitHardwareProgress(
        track: AudioTrack,
        totalFramesSubmitted: Long,
        cycleFrames: Long,
        dryFrames: Long,
        sampleRate: Int,
        totalDurationMs: Long,
        source: PlaybackSource,
        activeSampleId: Long?,
        loop: Boolean
    ) {
        val head = getPlaybackHeadFrames(track, totalFramesSubmitted)
        val cyclePos = if (loop && cycleFrames > 0L) head % cycleFrames else head.coerceAtMost(cycleFrames)
        val progress = (cyclePos.toFloat() / dryFrames.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val posMs = ((cyclePos * 1000L) / sampleRate).coerceAtMost(totalDurationMs)
        _state.value = PlaybackState(
            isPlaying = true,
            source = source,
            activeSampleId = activeSampleId,
            progress = progress,
            positionMs = posMs,
            totalDurationMs = totalDurationMs
        )
    }

    /**
     * Waits for the hardware AudioTrack ring buffer to finish playing submitted frames so short
     * clips and reverb tails never get truncated on stop().
     */
    private suspend fun drainHardwareBuffer(
        track: AudioTrack,
        targetFrames: Long,
        sampleRate: Int,
        onTick: (Long) -> Unit
    ) {
        val maxWaitMs = 450L
        val startWall = System.currentTimeMillis()
        var lastHead = -1L
        var stagnantTicks = 0
        while (System.currentTimeMillis() - startWall < maxWaitMs) {
            val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(targetFrames)
            onTick(min(head, targetFrames))
            if (head >= targetFrames) break
            if (head == lastHead) {
                stagnantTicks++
                // If hardware head stops advancing (e.g., short buffer or robolectric stub), exit cleanly
                if (stagnantTicks >= 4) break
            } else {
                stagnantTicks = 0
                lastHead = head
            }
            val remMs = (((targetFrames - head) * 1000L) / sampleRate.coerceAtLeast(8000)).coerceIn(8L, 25L)
            delay(remMs)
        }
        onTick(targetFrames)
    }

    private fun releaseTrackQuietly(track: AudioTrack?) {
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
    }
}
