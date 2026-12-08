package com.example

import com.example.audio.AudioDspProcessor
import com.example.audio.DrumKitSynthesizer
import com.example.audio.DrumPadAudioEngine
import com.example.audio.FlacEncoder
import com.example.audio.PcmAudioBuffer
import com.example.audio.SequenceRenderSegment
import com.example.audio.SpeedMode
import com.example.audio.WavIo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioEngineUnitTest {

    private fun generateSineBuffer(
        freqHz: Double = 440.0,
        durationSec: Double = 0.5,
        sampleRate: Int = 44100,
        channels: Int = 2
    ): PcmAudioBuffer {
        val frames = (sampleRate * durationSec).toInt()
        val samples = FloatArray(frames * channels)
        for (f in 0 until frames) {
            val v = (0.7 * sin(2.0 * PI * freqHz * f / sampleRate)).toFloat()
            for (c in 0 until channels) {
                samples[f * channels + c] = v
            }
        }
        return PcmAudioBuffer(samples, sampleRate, channels)
    }

    @Test
    fun wav16And24RoundTripPreservesDurationAndSignal() {
        val original = generateSineBuffer(durationSec = 0.25, sampleRate = 44100, channels = 2)
        val wav16File = File.createTempFile("choplab_16_", ".wav")
        val wav24File = File.createTempFile("choplab_24_", ".wav")
        try {
            FileOutputStream(wav16File).use { WavIo.writeWav16(it, original) }
            FileOutputStream(wav24File).use { WavIo.writeWav24(it, original) }

            val h16 = WavIo.readWavHeader(wav16File)
            val h24 = WavIo.readWavHeader(wav24File)
            assertEquals(16, h16.bitsPerSample)
            assertEquals(24, h24.bitsPerSample)
            assertEquals(44100, h24.sampleRate)
            assertEquals(2, h24.channels)
            assertTrue(abs(h24.durationMs - 250L) <= 2L)

            val slice = WavIo.readPcmSliceAsFloat(wav24File, 50L, 150L)
            assertTrue(abs(slice.durationMs - 100L) <= 2L)
            assertTrue(slice.samples.maxOf { abs(it) } > 0.6f)
        } finally {
            wav16File.delete()
            wav24File.delete()
        }
    }

    @Test
    fun speedUpAndSlowDownTapeAndPitchLockProduceExpectedDurations() {
        val original = generateSineBuffer(durationSec = 1.0, sampleRate = 44100, channels = 2)

        val fastTape = AudioDspProcessor.processSample(original, speed = 2.0f, speedMode = SpeedMode.TAPE_VARISPEED)
        assertTrue("2x tape should halve duration", abs(fastTape.durationMs - 500L) <= 15L)

        val slowTape = AudioDspProcessor.processSample(original, speed = 0.5f, speedMode = SpeedMode.TAPE_VARISPEED)
        assertTrue("0.5x tape should double duration", abs(slowTape.durationMs - 2000L) <= 20L)

        val fastPitchLock = AudioDspProcessor.processSample(original, speed = 1.5f, speedMode = SpeedMode.PITCH_LOCK)
        assertTrue("1.5x pitch-lock should be ~666ms", abs(fastPitchLock.durationMs - 666L) <= 30L)

        val slowPitchLock = AudioDspProcessor.processSample(original, speed = 0.75f, speedMode = SpeedMode.PITCH_LOCK)
        assertTrue("0.75x pitch-lock should be ~1333ms", abs(slowPitchLock.durationMs - 1333L) <= 35L)
    }

    @Test
    fun sequenceStitchingOrdersClipsWithRepeatsAndGaps() {
        val a = generateSineBuffer(freqHz = 220.0, durationSec = 0.2, sampleRate = 44100, channels = 1)
        val b = generateSineBuffer(freqHz = 440.0, durationSec = 0.3, sampleRate = 48000, channels = 2)

        val stitched = AudioDspProcessor.stitchSequence(
            segments = listOf(
                SequenceRenderSegment(buffer = a, repeatCount = 2, gapMs = 50), // (200 + 50)*2 = 500ms
                SequenceRenderSegment(buffer = b, repeatCount = 1, gapMs = 0)   // 300ms
            ),
            targetSampleRate = 44100,
            targetChannels = 2
        )
        assertEquals(44100, stitched.sampleRate)
        assertEquals(2, stitched.channels)
        assertTrue("Expected ~800ms stitched sequence, got ${stitched.durationMs}", abs(stitched.durationMs - 800L) <= 15L)
    }

    @Test
    fun flacEncoderProducesValidCompressedFlacStream() {
        val original = generateSineBuffer(freqHz = 440.0, durationSec = 0.4, sampleRate = 44100, channels = 2)
        val flacOut = ByteArrayOutputStream()
        FlacEncoder.encodeToFlac(flacOut, original)
        val bytes = flacOut.toByteArray()

        // Verify fLaC magic header
        assertTrue(bytes.size > 42)
        assertEquals('f'.code.toByte(), bytes[0])
        assertEquals('L'.code.toByte(), bytes[1])
        assertEquals('a'.code.toByte(), bytes[2])
        assertEquals('C'.code.toByte(), bytes[3])
        // Last metadata block (0x80) = STREAMINFO, length = 34 bytes
        assertEquals(0x80.toByte(), bytes[4])
        assertEquals(34.toByte(), bytes[7])

        // First frame sync code starts immediately after 4 + 4 + 34 = 42 bytes -> 0xFF 0xF8
        assertEquals(0xFF.toByte(), bytes[42])
        assertEquals(0xF8.toByte(), bytes[43])

        // Raw 16-bit stereo PCM size is 44100 * 0.4 * 2 * 2 = 70560 bytes; FLAC fixed LPC should compress cleanly!
        val rawPcmSize = original.samples.size * 2
        assertTrue(
            "Expected compressed FLAC (${bytes.size}) < raw PCM ($rawPcmSize)",
            bytes.size < rawPcmSize
        )
    }

    @Test
    fun pitchShiftReverbAndReverseProcessAudioCleanly() {
        val original = generateSineBuffer(freqHz = 440.0, durationSec = 0.5, sampleRate = 44100, channels = 2)

        // Independent pitch shift (+7 semitones) should keep duration ~500ms
        val pitchedUp = AudioDspProcessor.processSample(
            buffer = original,
            speed = 1.0f,
            speedMode = SpeedMode.PITCH_LOCK,
            pitchSemitones = 7.0f
        )
        assertTrue("Pitch shift +7st should preserve duration (~500ms), got ${pitchedUp.durationMs}", abs(pitchedUp.durationMs - 500L) <= 45L)
        assertTrue("Pitched signal should remain non-silent", pitchedUp.samples.maxOf { abs(it) } > 0.25f)

        // Studio reverb should append natural stereo decay tail
        val reverbed = AudioDspProcessor.processSample(
            buffer = original,
            reverbMix = 0.5f,
            reverbRoomSize = 0.7f
        )
        assertEquals(2, reverbed.channels)
        assertTrue("Reverb should extend duration with decay tail", reverbed.durationMs > original.durationMs + 150L)
        assertTrue("Reverb output should stay within [-1, 1]", reverbed.samples.all { it in -1f..1f })

        // Reverse should invert frame order cleanly
        val ramp = PcmAudioBuffer(floatArrayOf(0.1f, 0.2f, 0.5f, 0.6f, 0.9f, 1.0f), 44100, 2)
        val rev = AudioDspProcessor.reverseFrames(ramp)
        assertEquals(0.9f, rev.samples[0], 0.001f)
        assertEquals(1.0f, rev.samples[1], 0.001f)
        assertEquals(0.1f, rev.samples[4], 0.001f)
        assertEquals(0.2f, rev.samples[5], 0.001f)
    }

    @Test
    fun zoomedRegionWaveformPeaksReturnExactBinCount() {
        val original = generateSineBuffer(durationSec = 1.0, sampleRate = 44100, channels = 2)
        val wavFile = File.createTempFile("choplab_zoom_", ".wav")
        try {
            FileOutputStream(wavFile).use { WavIo.writeWav16(it, original) }
            val peaks = WavIo.computeRegionWaveformPeaksFromWav(wavFile, startMs = 200L, endMs = 450L, numBins = 140)
            assertEquals(140, peaks.size)
            assertTrue(peaks.all { it in 0.04f..1.0f })
        } finally {
            wavFile.delete()
        }
    }

    @Test
    fun streamCopyPcmSliceToWavPreservesDurationAndAmplitude() {
        val original = generateSineBuffer(freqHz = 330.0, durationSec = 1.0, sampleRate = 44100, channels = 2)
        val srcFile = File.createTempFile("choplab_src_", ".wav")
        val dstFile = File.createTempFile("choplab_slice_", ".wav")
        try {
            FileOutputStream(srcFile).use { WavIo.writeWav16(it, original) }
            val sliceHeader = WavIo.streamCopyPcmSliceToWav(srcFile, dstFile, startMs = 250L, endMs = 750L)
            assertEquals(44100, sliceHeader.sampleRate)
            assertEquals(2, sliceHeader.channels)
            assertEquals(16, sliceHeader.bitsPerSample)
            assertTrue("Expected ~500ms slice, got ${sliceHeader.durationMs}", abs(sliceHeader.durationMs - 500L) <= 2L)

            val readBack = WavIo.readPcmSliceAsFloat(dstFile, 0L, 500L)
            assertTrue(readBack.samples.maxOf { abs(it) } > 0.6f)
        } finally {
            srcFile.delete()
            dstFile.delete()
        }
    }

    @Test
    fun downmix51And8BitPcmPreserveCenterAndSignalRange() {
        // 5.1 (6-channel) 16-bit PCM frame with audio ONLY in Center channel (index 2 = 20000)
        val pcm51 = ByteArray(12) // 1 frame * 6 channels * 2 bytes
        val centerSample = 20000
        pcm51[4] = (centerSample and 0xFF).toByte()
        pcm51[5] = ((centerSample shr 8) and 0xFF).toByte()

        val stereoOut = com.example.audio.AudioDecoderEngine.convertDecodedPcmToPcm16(
            raw = pcm51,
            sizeBytes = pcm51.size,
            srcChannels = 6,
            pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT
        )
        assertEquals(4, stereoOut.size) // 1 stereo 16-bit frame
        val outL = ((stereoOut[1].toInt() shl 8) or (stereoOut[0].toInt() and 0xFF)).toShort()
        val outR = ((stereoOut[3].toInt() shl 8) or (stereoOut[2].toInt() and 0xFF)).toShort()
        assertTrue("Center channel must downmix into L ($outL)", outL > 5000)
        assertTrue("Center channel must downmix into R ($outR)", outR > 5000)
        assertEquals(outL, outR)

        // 8-bit unsigned stereo PCM: L=255 (+1.0), R=0 (-1.0)
        val pcm8 = byteArrayOf(255.toByte(), 0.toByte())
        val converted8 = com.example.audio.AudioDecoderEngine.convertDecodedPcmToPcm16(
            raw = pcm8,
            sizeBytes = pcm8.size,
            srcChannels = 2,
            pcmEncoding = android.media.AudioFormat.ENCODING_PCM_8BIT
        )
        assertEquals(4, converted8.size)
        val l8 = ((converted8[1].toInt() shl 8) or (converted8[0].toInt() and 0xFF)).toShort()
        val r8 = ((converted8[3].toInt() shl 8) or (converted8[2].toInt() and 0xFF)).toShort()
        assertTrue("Expected positive full-scale L from 8-bit 255, got $l8", l8 > 30000)
        assertTrue("Expected negative full-scale R from 8-bit 0, got $r8", r8 < -30000)
    }

    @Test
    fun stereoReverbPreservesStereoImageAcrossSampleRates() {
        // Hard-panned Left-only sine signal at 48 kHz
        val sr = 48000
        val frames = (sr * 0.35).toInt()
        val samples = FloatArray(frames * 2)
        for (f in 0 until frames) {
            samples[f * 2] = (0.7 * sin(2.0 * PI * 440.0 * f / sr)).toFloat()
            samples[f * 2 + 1] = 0f
        }
        val hardLeft = PcmAudioBuffer(samples, sr, 2)
        val wet = AudioDspProcessor.applyStudioReverb(hardLeft, wetMix = 0.6f, roomSize = 0.65f)

        var energyL = 0.0
        var energyR = 0.0
        for (f in 0 until wet.frameCount) {
            val l = wet.samples[f * 2]
            val r = wet.samples[f * 2 + 1]
            assertTrue("Reverb sample L out of bounds", l.isFinite() && l in -1f..1f)
            assertTrue("Reverb sample R out of bounds", r.isFinite() && r in -1f..1f)
            energyL += (l * l).toDouble()
            energyR += (r * r).toDouble()
        }
        assertTrue("Stereo reverb should preserve stronger Left channel energy", energyL > energyR * 1.5)
        assertTrue("Stereo reverb should add natural room cross-bleed in Right channel", energyR > 0.01)
    }

    @Test
    fun extremeSpeedAndPitchCombinationsRemainFiniteAndBounded() {
        val original = generateSineBuffer(freqHz = 300.0, durationSec = 0.4, sampleRate = 44100, channels = 2)

        val fastLow = AudioDspProcessor.processSample(
            buffer = original,
            speed = 3.0f,
            speedMode = SpeedMode.PITCH_LOCK,
            pitchSemitones = -12f
        )
        assertTrue(fastLow.frameCount > 0)
        assertTrue(fastLow.samples.all { it.isFinite() && it in -1f..1f })
        assertTrue(fastLow.samples.maxOf { abs(it) } > 0.1f)

        val slowHigh = AudioDspProcessor.processSample(
            buffer = original,
            speed = 0.25f,
            speedMode = SpeedMode.PITCH_LOCK,
            pitchSemitones = 12f
        )
        assertTrue(slowHigh.frameCount > 0)
        assertTrue(slowHigh.samples.all { it.isFinite() && it in -1f..1f })
        assertTrue(slowHigh.samples.maxOf { abs(it) } > 0.1f)
    }

    @Test
    fun fxDurationGuardrailBlocksOver90SecondsAndAllowsNormalSelections() {
        AudioDspProcessor.validateFxDuration(60_000L)
        AudioDspProcessor.validateFxDuration(90_000L)

        var threw = false
        try {
            AudioDspProcessor.validateFxDuration(90_001L)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected validateFxDuration to reject >90s FX render", threw)
    }

    @Test
    fun flacEncoderRespectsCancellationCallback() {
        val original = generateSineBuffer(durationSec = 0.4, sampleRate = 44100, channels = 2)
        var calls = 0
        var cancelled = false
        try {
            FlacEncoder.encodeToFlac(ByteArrayOutputStream(), original) {
                calls++
                if (calls >= 2) throw IllegalStateException("Cancelled by test")
            }
        } catch (e: IllegalStateException) {
            cancelled = e.message == "Cancelled by test"
        }
        assertTrue("Expected FlacEncoder to honor cancellation callback", cancelled)
    }

    @Test
    fun drumPadPolyphonicMixSoftClipsAndCompletesVoices() {
        val frames = 128
        val v1Samples = FloatArray(frames * 2) { 0.8f }
        val v2Samples = FloatArray(frames * 2) { 0.7f }
        val voice1 = DrumPadAudioEngine.ActiveVoice(
            padIndex = 0,
            buffer = PcmAudioBuffer(v1Samples, 44100, 2),
            gain = 1.0f,
            chokeGroup = 1
        )
        val voice2 = DrumPadAudioEngine.ActiveVoice(
            padIndex = 6,
            buffer = PcmAudioBuffer(v2Samples, 44100, 2),
            gain = 1.0f,
            chokeGroup = 0
        )
        val activeVoices = mutableListOf(voice1, voice2)
        val out = FloatArray(frames * 2)

        val hadAudio = DrumPadAudioEngine.mixVoicesBlock(
            voices = activeVoices,
            outInterleaved = out,
            blockFrames = frames,
            masterGain = 1.0f
        )
        assertTrue("Expected mixer to report active audio", hadAudio)
        assertTrue("Summed 1.5f signal should soft-clip safely inside (-1, 1)", out.all { it in 0.85f..0.99f })
        assertTrue("Finished 128-frame voices should be pruned automatically", activeVoices.isEmpty())

        val secondBlock = DrumPadAudioEngine.mixVoicesBlock(activeVoices, out, frames, masterGain = 1.0f)
        assertTrue("Empty voice list should output silence", !secondBlock && out.all { it == 0f })
    }

    @Test
    fun drumKitSynthesizerGeneratesNineValidStudioWavPads() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "choplab_808_${System.nanoTime()}").apply { mkdirs() }
        try {
            val pads = DrumKitSynthesizer.synthesizeStudio808Kit(tempDir)
            assertEquals(9, pads.size)
            assertEquals((0..8).toList(), pads.map { it.padIndex })
            assertEquals(1, pads[0].chokeGroup) // Closed Hat -> Group A
            assertEquals(1, pads[1].chokeGroup) // Open Hat -> Group A
            for (pad in pads) {
                assertTrue("Pad WAV must exist: ${pad.name}", pad.wavFile.exists())
                val header = WavIo.readWavHeader(pad.wavFile)
                assertEquals(44100, header.sampleRate)
                assertEquals(2, header.channels)
                assertEquals(16, header.bitsPerSample)
                assertTrue("Pad ${pad.name} must have audio duration", header.durationMs >= 50L)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
