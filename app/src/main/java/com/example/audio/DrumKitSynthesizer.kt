package com.example.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

data class SynthesizedDrumPad(
    val padIndex: Int,
    val name: String,
    val wavFile: File,
    val durationMs: Long,
    val chokeGroup: Int,
    val accentColorIndex: Int,
    val peaks: List<Float>
)

/**
 * Synthesizes a punchy 9-pad studio 808/electronic drum kit as real 16-bit PCM WAV samples
 * so users can start finger-drumming immediately or mix with their own sliced samples.
 */
object DrumKitSynthesizer {

    private const val SAMPLE_RATE = 44100

    fun synthesizeStudio808Kit(samplesDir: File): List<SynthesizedDrumPad> {
        samplesDir.mkdirs()
        val specs = listOf(
            // Top row (P1–P3): Highs & Percussion
            DrumSpec(0, "Closed Hat", 0.08, chokeGroup = 1, colorIdx = 1) { sr, frames -> synthHat(sr, frames, open = false) },
            DrumSpec(1, "Open Hat", 0.34, chokeGroup = 1, colorIdx = 1) { sr, frames -> synthHat(sr, frames, open = true) },
            DrumSpec(2, "Fm9 Stab", 0.55, chokeGroup = 2, colorIdx = 3) { sr, frames -> synthChordStab(sr, frames) },
            // Middle row (P4–P6): Snares & Toms
            DrumSpec(3, "Rimshot", 0.11, chokeGroup = 0, colorIdx = 2) { sr, frames -> synthRimshot(sr, frames) },
            DrumSpec(4, "808 Clap", 0.24, chokeGroup = 0, colorIdx = 5) { sr, frames -> synthClap(sr, frames) },
            DrumSpec(5, "Low Tom", 0.30, chokeGroup = 0, colorIdx = 4) { sr, frames -> synthTom(sr, frames, baseFreq = 92.0) },
            // Bottom row (P7–P9): Foundation (Kick, Snare, Sub 808) — ergonomic thumb position
            DrumSpec(6, "808 Kick", 0.42, chokeGroup = 0, colorIdx = 0) { sr, frames -> synthKick(sr, frames, punchy = true) },
            DrumSpec(7, "Crisp Snare", 0.22, chokeGroup = 0, colorIdx = 2) { sr, frames -> synthSnare(sr, frames) },
            DrumSpec(8, "Sub 808", 0.65, chokeGroup = 2, colorIdx = 0) { sr, frames -> synthKick(sr, frames, punchy = false) }
        )

        return specs.map { spec ->
            val frames = (SAMPLE_RATE * spec.durationSec).roundToInt().coerceAtLeast(1024)
            val buffer = AudioDspProcessor.normalizePeak(
                PcmAudioBuffer(spec.render(SAMPLE_RATE, frames), SAMPLE_RATE, 2),
                targetPeakDb = -1.2f
            )
            val file = File(samplesDir, "kit_pad${spec.padIndex}_${UUID.randomUUID()}.wav")
            BufferedOutputStream(FileOutputStream(file), 32768).use { out ->
                WavIo.writeWav16(out, buffer)
            }
            val peaks = WavIo.computeWaveformPeaksFromFloat(buffer.samples, 2, numBins = 120)
            SynthesizedDrumPad(
                padIndex = spec.padIndex,
                name = spec.name,
                wavFile = file,
                durationMs = buffer.durationMs.coerceAtLeast(50L),
                chokeGroup = spec.chokeGroup,
                accentColorIndex = spec.colorIdx,
                peaks = peaks
            )
        }
    }

    private data class DrumSpec(
        val padIndex: Int,
        val name: String,
        val durationSec: Double,
        val chokeGroup: Int,
        val colorIdx: Int,
        val render: (Int, Int) -> FloatArray
    )

    private fun synthKick(sr: Int, frames: Int, punchy: Boolean): FloatArray {
        val out = FloatArray(frames * 2)
        val baseFreq = if (punchy) 48.0 else 38.0
        val sweep = if (punchy) 155.0 else 95.0
        val sweepDecay = if (punchy) 38.0 else 26.0
        val ampDecay = if (punchy) 7.5 else 3.4
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val phase = 2.0 * PI * (baseFreq * t + (sweep / sweepDecay) * (1.0 - exp(-t * sweepDecay)))
            val click = if (punchy) sin(2.0 * PI * 1800.0 * t) * exp(-t * 220.0) * 0.25 else 0.0
            val env = exp(-t * ampDecay) * (1.0 - exp(-t * 700.0))
            val body = tanh((sin(phase) * 1.35 + click) * env).toFloat()
            out[f * 2] = body
            out[f * 2 + 1] = body
        }
        return out
    }

    private fun synthSnare(sr: Int, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val rng = Random(101)
        var prevNoise = 0.0
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val bodyFreq = 185.0 + 95.0 * exp(-t * 45.0)
            val body = sin(2.0 * PI * bodyFreq * t) * exp(-t * 20.0) * 0.55
            val raw = rng.nextDouble() * 2.0 - 1.0
            val hp = raw - prevNoise * 0.6
            prevNoise = raw
            val wire = hp * exp(-t * 16.0) * 0.65
            val v = tanh((body + wire) * 1.2).toFloat()
            out[f * 2] = v
            out[f * 2 + 1] = v
        }
        return out
    }

    private fun synthClap(sr: Int, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val rng = Random(202)
        var lp = 0.0
        var hp = 0.0
        var prev = 0.0
        val burstOffsets = doubleArrayOf(0.0, 0.011, 0.022, 0.032)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            var env = 0.0
            for (i in burstOffsets.indices) {
                val dt = t - burstOffsets[i]
                if (dt >= 0.0) {
                    val decay = if (i == burstOffsets.lastIndex) 14.0 else 110.0
                    env += exp(-dt * decay)
                }
            }
            val raw = rng.nextDouble() * 2.0 - 1.0
            hp = raw - prev * 0.72
            prev = raw
            lp = lp * 0.55 + hp * 0.45
            val stereoSpread = if (f % 2 == 0) 1.0 else 0.96
            out[f * 2] = tanh(lp * env * 0.85).toFloat()
            out[f * 2 + 1] = tanh(lp * env * 0.85 * stereoSpread).toFloat()
        }
        return out
    }

    private fun synthHat(sr: Int, frames: Int, open: Boolean): FloatArray {
        val out = FloatArray(frames * 2)
        val rng = Random(if (open) 303 else 304)
        val decay = if (open) 9.5 else 68.0
        var prev1 = 0.0
        var prev2 = 0.0
        val metallicFreqs = doubleArrayOf(3100.0, 4210.0, 5620.0, 7480.0)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val raw = rng.nextDouble() * 2.0 - 1.0
            val hp1 = raw - prev1 * 0.88
            prev1 = raw
            val hp2 = hp1 - prev2 * 0.82
            prev2 = hp1
            var metal = 0.0
            for (mf in metallicFreqs) {
                metal += sin(2.0 * PI * mf * t)
            }
            val env = exp(-t * decay) * (1.0 - exp(-t * 1500.0))
            val sig = (hp2 * 0.65 + (metal * 0.09)) * env
            val vL = (sig * 0.94).toFloat().coerceIn(-1f, 1f)
            val vR = (sig * 1.0).toFloat().coerceIn(-1f, 1f)
            out[f * 2] = vL
            out[f * 2 + 1] = vR
        }
        return out
    }

    private fun synthRimshot(sr: Int, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val click = sin(2.0 * PI * 1650.0 * t) * exp(-t * 95.0) * 0.6
            val knock = sin(2.0 * PI * 460.0 * t) * exp(-t * 48.0) * 0.65
            val v = tanh((click + knock) * 1.3).toFloat()
            out[f * 2] = v
            out[f * 2 + 1] = v
        }
        return out
    }

    private fun synthTom(sr: Int, frames: Int, baseFreq: Double): FloatArray {
        val out = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val phase = 2.0 * PI * (baseFreq * t + (65.0 / 22.0) * (1.0 - exp(-t * 22.0)))
            val env = exp(-t * 10.5) * (1.0 - exp(-t * 600.0))
            val v = tanh(sin(phase) * env * 1.25).toFloat()
            out[f * 2] = v
            out[f * 2 + 1] = v
        }
        return out
    }

    private fun synthChordStab(sr: Int, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val freqs = doubleArrayOf(174.61, 207.65, 261.63, 311.13, 392.00) // Warm Fm9
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val env = (1.0 - exp(-t * 140.0)) * exp(-t * 4.8)
            var sumL = 0.0
            var sumR = 0.0
            for (i in freqs.indices) {
                val freq = freqs[i]
                val tone = sin(2.0 * PI * freq * t) + 0.35 * sin(4.0 * PI * freq * t) * exp(-t * 7.0)
                val pan = 0.25 + 0.5 * (i.toDouble() / (freqs.size - 1))
                sumL += tone * (1.0 - pan)
                sumR += tone * pan
            }
            out[f * 2] = tanh(sumL * env * 0.42).toFloat()
            out[f * 2 + 1] = tanh(sumR * env * 0.42).toFloat()
        }
        return out
    }
}
