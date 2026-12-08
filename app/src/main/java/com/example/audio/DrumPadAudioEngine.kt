package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * Polyphonic real-time 9-pad drum machine audio mixer backed by a low-latency streaming AudioTrack.
 * Supports simultaneous multi-pad hits, choke groups (e.g. closed hi-hat cuts open hi-hat),
 * per-pad volume, master soft-clipping, and automatic idle sleep for zero battery drain.
 */
class DrumPadAudioEngine {

    companion object {
        const val MIX_SAMPLE_RATE = 44100
        const val MIX_CHANNELS = 2
        const val BLOCK_FRAMES = 256 // ~5.8 ms per mix block
        const val MAX_POLYPHONY = 16
        const val MAX_PAD_DURATION_MS = 30_000L
        private const val IDLE_SLEEP_BLOCKS = 500 // ~2.9 seconds of silence before AudioTrack sleeps

        /**
         * Pure DSP block mixer: sums active voices into [outInterleaved] (length = blockFrames * 2),
         * advances voice playheads, removes finished voices, and applies gentle soft-clipping.
         * Exposed as a pure function for deterministic unit testing.
         */
        fun mixVoicesBlock(
            voices: MutableList<ActiveVoice>,
            outInterleaved: FloatArray,
            blockFrames: Int,
            masterGain: Float = 1.0f
        ): Boolean {
            outInterleaved.fill(0f)
            if (voices.isEmpty()) return false

            var anyActive = false
            val finished = ArrayList<ActiveVoice>()

            for (voice in voices) {
                val src = voice.buffer.samples
                val totalFrames = voice.buffer.frameCount
                var pos = voice.framePosition
                if (pos >= totalFrames) {
                    finished.add(voice)
                    continue
                }
                anyActive = true
                val gain = voice.gain
                val framesToMix = min(blockFrames, totalFrames - pos)
                for (f in 0 until framesToMix) {
                    val srcIdx = (pos + f) * 2
                    val dstIdx = f * 2
                    outInterleaved[dstIdx] += src[srcIdx] * gain
                    outInterleaved[dstIdx + 1] += src[srcIdx + 1] * gain
                }
                pos += framesToMix
                voice.framePosition = pos
                if (pos >= totalFrames) {
                    finished.add(voice)
                }
            }

            if (finished.isNotEmpty()) {
                voices.removeAll(finished.toSet())
            }

            if (anyActive) {
                val totalSamples = blockFrames * 2
                for (i in 0 until totalSamples) {
                    val v = outInterleaved[i] * masterGain
                    outInterleaved[i] = if (abs(v) > 0.90f) {
                        tanh(v.toDouble()).toFloat()
                    } else {
                        v
                    }
                }
            }
            return anyActive
        }
    }

    data class ActiveVoice(
        val padIndex: Int,
        val buffer: PcmAudioBuffer,
        @Volatile var framePosition: Int = 0,
        val gain: Float = 1.0f,
        val chokeGroup: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val padBuffers = ConcurrentHashMap<Int, PcmAudioBuffer>()
    private val activeVoices = CopyOnWriteArrayList<ActiveVoice>()
    private val mixerRunning = AtomicBoolean(false)
    private val masterVolume = AtomicReference(0.95f)
    private var mixerJob: Job? = null

    /**
     * Caches a pre-rendered pad buffer normalized to 44.1 kHz stereo for zero-latency triggering.
     */
    fun loadPadBuffer(padIndex: Int, rawBuffer: PcmAudioBuffer) {
        if (padIndex !in 0..8 || rawBuffer.frameCount <= 0) return
        val stereo = AudioDspProcessor.ensureChannels(rawBuffer, MIX_CHANNELS)
        val rateMatched = AudioDspProcessor.resampleToRate(stereo, MIX_SAMPLE_RATE)
        val maxFrames = ((MAX_PAD_DURATION_MS * MIX_SAMPLE_RATE) / 1000L).toInt()
        val finalBuf = if (rateMatched.frameCount > maxFrames) {
            PcmAudioBuffer(
                samples = rateMatched.samples.copyOf(maxFrames * MIX_CHANNELS),
                sampleRate = MIX_SAMPLE_RATE,
                channels = MIX_CHANNELS
            )
        } else {
            rateMatched
        }
        padBuffers[padIndex] = finalBuf
    }

    fun unloadPad(padIndex: Int) {
        padBuffers.remove(padIndex)
        activeVoices.removeIf { it.padIndex == padIndex }
    }

    fun isPadLoaded(padIndex: Int): Boolean = padBuffers.containsKey(padIndex)

    fun setMasterVolume(volume: Float) {
        masterVolume.set(volume.coerceIn(0f, 1.4f))
    }

    /**
     * Fires a pad immediately with polyphony & optional choke-group cutoff.
     * Returns true if audio was triggered.
     */
    fun triggerPad(
        padIndex: Int,
        volume: Float = 1.0f,
        velocity: Float = 1.0f,
        chokeGroup: Int = 0,
        retriggerSamePad: Boolean = true
    ): Boolean {
        val buf = padBuffers[padIndex] ?: return false
        if (buf.frameCount <= 0) return false

        if (chokeGroup > 0) {
            activeVoices.removeIf { it.chokeGroup == chokeGroup }
        }
        if (retriggerSamePad) {
            activeVoices.removeIf { it.padIndex == padIndex }
        }
        while (activeVoices.size >= MAX_POLYPHONY) {
            activeVoices.removeAt(0)
        }

        val gain = (volume.coerceIn(0f, 1.5f) * velocity.coerceIn(0.15f, 1.0f))
        activeVoices.add(
            ActiveVoice(
                padIndex = padIndex,
                buffer = buf,
                framePosition = 0,
                gain = gain,
                chokeGroup = chokeGroup
            )
        )
        ensureMixerStarted()
        return true
    }

    fun stopAllVoices() {
        activeVoices.clear()
    }

    fun release() {
        activeVoices.clear()
        padBuffers.clear()
        mixerJob?.cancel()
        mixerJob = null
        mixerRunning.set(false)
    }

    private fun ensureMixerStarted() {
        if (!mixerRunning.compareAndSet(false, true)) return
        mixerJob = scope.launch {
            var track: AudioTrack? = null
            try {
                track = buildLowLatencyAudioTrack()
                track.play()

                val mixFloat = FloatArray(BLOCK_FRAMES * MIX_CHANNELS)
                val outShort = ShortArray(BLOCK_FRAMES * MIX_CHANNELS)
                var idleBlocks = 0

                while (isActive) {
                    val hadAudio = mixVoicesBlock(
                        voices = activeVoices,
                        outInterleaved = mixFloat,
                        blockFrames = BLOCK_FRAMES,
                        masterGain = masterVolume.get()
                    )
                    if (hadAudio) {
                        idleBlocks = 0
                        for (i in mixFloat.indices) {
                            outShort[i] = (mixFloat[i].coerceIn(-1f, 1f) * 32767f)
                                .roundToInt().coerceIn(-32768, 32767).toShort()
                        }
                        val written = track.write(outShort, 0, outShort.size)
                        if (written <= 0) break
                    } else {
                        idleBlocks++
                        if (idleBlocks >= IDLE_SLEEP_BLOCKS && activeVoices.isEmpty()) {
                            break
                        }
                        outShort.fill(0)
                        val written = track.write(outShort, 0, outShort.size)
                        if (written <= 0) break
                    }
                }
            } finally {
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.stop() }
                runCatching { track?.release() }
                mixerRunning.set(false)
                // If a pad hit arrived during teardown, restart seamlessly
                if (activeVoices.isNotEmpty()) {
                    ensureMixerStarted()
                }
            }
        }
    }

    private fun buildLowLatencyAudioTrack(): AudioTrack {
        val minBufBytes = AudioTrack.getMinBufferSize(
            MIX_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(BLOCK_FRAMES * MIX_CHANNELS * 2 * 2)

        val builder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(MIX_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        return builder.build()
    }
}
