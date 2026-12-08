package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

enum class SpeedMode(val storageKey: String) {
    TAPE_VARISPEED("TAPE"),
    PITCH_LOCK("PITCH_LOCK");

    companion object {
        fun fromKey(key: String): SpeedMode =
            entries.firstOrNull { it.storageKey == key } ?: TAPE_VARISPEED
    }
}

data class SequenceRenderSegment(
    val buffer: PcmAudioBuffer,
    val repeatCount: Int = 1,
    val gapMs: Int = 0
)

object AudioDspProcessor {

    /**
     * Safe maximum duration (90s) for single-slice in-memory DSP FX (WSOLA, Reverb, Reverse)
     * to prevent out-of-memory pressure on mid-range Android devices when working with 3–10 min songs.
     */
    const val MAX_FX_RENDER_DURATION_MS: Long = 90_000L

    fun hasActiveFx(
        speed: Float = 1.0f,
        pitchSemitones: Float = 0f,
        reverbMix: Float = 0f,
        reverse: Boolean = false,
        gain: Float = 1.0f
    ): Boolean {
        return reverse ||
            abs(speed - 1.0f) >= 0.005f ||
            abs(pitchSemitones) >= 0.05f ||
            reverbMix > 0.005f ||
            abs(gain - 1.0f) >= 0.005f
    }

    fun validateFxDuration(durationMs: Long) {
        require(durationMs <= MAX_FX_RENDER_DURATION_MS) {
            "Selection is longer than 90s for live FX rendering. Shorten the selection under 90s or reset FX to stream directly from disk."
        }
    }

    /**
     * Applies reverse, speed-up/slow-down (Tape Varispeed or WSOLA Pitch-Lock),
     * independent semitone pitch shift (-12..+12 st), studio stereo reverb, gain, and fades.
     */
    fun processSample(
        buffer: PcmAudioBuffer,
        speed: Float = 1.0f,
        speedMode: SpeedMode = SpeedMode.TAPE_VARISPEED,
        pitchSemitones: Float = 0f,
        reverbMix: Float = 0f,
        reverbRoomSize: Float = 0.5f,
        reverse: Boolean = false,
        gain: Float = 1.0f,
        fadeInMs: Int = 5,
        fadeOutMs: Int = 8
    ): PcmAudioBuffer {
        if (buffer.samples.isEmpty() || buffer.frameCount == 0) return buffer
        val clampedSpeed = speed.coerceIn(0.25f, 3.0f)
        val clampedPitch = pitchSemitones.coerceIn(-12f, 12f)
        val pitchFactor = 2.0.pow(clampedPitch / 12.0).toFloat()

        var working = if (reverse) reverseFrames(buffer) else buffer

        val hasSpeedChange = abs(clampedSpeed - 1.0f) >= 0.005f
        val hasPitchChange = abs(clampedPitch) >= 0.05f

        working = when {
            !hasSpeedChange && !hasPitchChange -> {
                PcmAudioBuffer(working.samples.copyOf(), working.sampleRate, working.channels)
            }
            speedMode == SpeedMode.TAPE_VARISPEED && !hasPitchChange -> {
                resampleVarispeed(working, clampedSpeed)
            }
            speedMode == SpeedMode.TAPE_VARISPEED && hasPitchChange -> {
                // Tape varispeed shifts pitch by speed, plus user's extra pitchSemitones
                val resampled = resampleVarispeed(working, clampedSpeed * pitchFactor)
                timeStretchWsolaStaged(resampled, 1.0f / pitchFactor)
            }
            else -> {
                // PITCH_LOCK mode: keep musical pitch unless user explicitly dials pitchSemitones
                val resampled = if (hasPitchChange) resampleVarispeed(working, pitchFactor) else working
                val wsolaSpeed = clampedSpeed / pitchFactor
                if (abs(wsolaSpeed - 1.0f) >= 0.005f) {
                    timeStretchWsolaStaged(resampled, wsolaSpeed)
                } else {
                    PcmAudioBuffer(resampled.samples.copyOf(), resampled.sampleRate, resampled.channels)
                }
            }
        }

        if (reverbMix > 0.005f) {
            working = applyStudioReverb(
                buffer = working,
                wetMix = reverbMix.coerceIn(0f, 1f),
                roomSize = reverbRoomSize.coerceIn(0.15f, 0.95f)
            )
        }

        applyGainAndSoftLimit(working.samples, gain.coerceIn(0f, 2.0f))
        applyCosineFades(working, fadeInMs, fadeOutMs)
        return working
    }

    /**
     * Runs WSOLA time-stretching in two gentler sqrt stages when extreme combined speed + pitch
     * ratios exceed 2.0x or drop below 0.5x, preventing coarse grain artifacts.
     */
    private fun timeStretchWsolaStaged(buffer: PcmAudioBuffer, speed: Float): PcmAudioBuffer {
        val clamped = speed.coerceIn(0.25f, 4.0f)
        return if (clamped > 2.0f || clamped < 0.5f) {
            val stageSpeed = kotlin.math.sqrt(clamped.toDouble()).toFloat()
            val mid = timeStretchWsola(buffer, stageSpeed)
            timeStretchWsola(mid, stageSpeed)
        } else {
            timeStretchWsola(buffer, clamped)
        }
    }

    /**
     * Stereo algorithmic Freeverb / Schroeder studio reverb with 4 lowpass-damped comb filters
     * and 2 series allpass diffusers per channel, stereo spread, and smooth reverb tail.
     */
    fun applyStudioReverb(
        buffer: PcmAudioBuffer,
        wetMix: Float,
        roomSize: Float = 0.55f
    ): PcmAudioBuffer {
        if (buffer.frameCount == 0 || wetMix <= 0.005f) return buffer
        val stereo = ensureChannels(buffer, 2)
        val sr = stereo.sampleRate
        val scale = sr / 44100.0
        val inFrames = stereo.frameCount

        // Append natural decay tail proportional to room size (capped smoothly at 1.2s)
        val tailFrames = ((0.22 + roomSize * 0.95) * sr).roundToInt().coerceIn(2048, (sr * 1.2).roundToInt())
        val totalFrames = inFrames + tailFrames
        val out = FloatArray(totalFrames * 2)

        // Classic Freeverb-inspired mutually prime comb & allpass delay lengths
        val baseCombs = intArrayOf(1116, 1188, 1277, 1356)
        val baseAllpass = intArrayOf(556, 441)
        val stereoSpread = (23 * scale).roundToInt().coerceAtLeast(1)

        val feedback = (0.72f + roomSize * 0.23f).coerceIn(0.65f, 0.94f)
        // Sample-rate-compensated one-pole damping so 44.1 kHz and 48 kHz share the same HF tone
        val damp1 = 0.28.pow(44100.0 / sr.coerceAtLeast(8000)).toFloat().coerceIn(0.1f, 0.7f)
        val damp2 = 1f - damp1

        val combsL = Array(baseCombs.size) { i ->
            FloatArray((baseCombs[i] * scale).roundToInt().coerceAtLeast(32))
        }
        val combsR = Array(baseCombs.size) { i ->
            FloatArray((baseCombs[i] * scale).roundToInt().coerceAtLeast(32) + stereoSpread)
        }
        val combIdxL = IntArray(baseCombs.size)
        val combIdxR = IntArray(baseCombs.size)
        val combFiltL = FloatArray(baseCombs.size)
        val combFiltR = FloatArray(baseCombs.size)

        val apL = Array(baseAllpass.size) { i ->
            FloatArray((baseAllpass[i] * scale).roundToInt().coerceAtLeast(16))
        }
        val apR = Array(baseAllpass.size) { i ->
            FloatArray((baseAllpass[i] * scale).roundToInt().coerceAtLeast(16) + stereoSpread)
        }
        val apIdxL = IntArray(baseAllpass.size)
        val apIdxR = IntArray(baseAllpass.size)

        val dryGain = (1f - wetMix * 0.55f).coerceIn(0.35f, 1f)
        val wetGain = wetMix * 0.65f
        val src = stereo.samples

        for (f in 0 until totalFrames) {
            val inL = if (f < inFrames) src[f * 2] else 0f
            val inR = if (f < inFrames) src[f * 2 + 1] else 0f
            // Preserve true stereo L/R image with gentle 15% natural room cross-bleed
            val feedL = (inL * 0.85f + inR * 0.15f) * 0.36f
            val feedR = (inR * 0.85f + inL * 0.15f) * 0.36f

            var sumL = 0f
            var sumR = 0f
            for (c in baseCombs.indices) {
                val bufL = combsL[c]
                val idxL = combIdxL[c]
                val delayedL = bufL[idxL]
                combFiltL[c] = delayedL * damp2 + combFiltL[c] * damp1
                bufL[idxL] = feedL + combFiltL[c] * feedback
                combIdxL[c] = if (idxL + 1 >= bufL.size) 0 else idxL + 1
                sumL += delayedL

                val bufR = combsR[c]
                val idxR = combIdxR[c]
                val delayedR = bufR[idxR]
                combFiltR[c] = delayedR * damp2 + combFiltR[c] * damp1
                bufR[idxR] = feedR + combFiltR[c] * feedback
                combIdxR[c] = if (idxR + 1 >= bufR.size) 0 else idxR + 1
                sumR += delayedR
            }

            var diffL = sumL
            var diffR = sumR
            for (a in baseAllpass.indices) {
                val bufL = apL[a]
                val idxL = apIdxL[a]
                val delayedL = bufL[idxL]
                val outL = -diffL + delayedL
                bufL[idxL] = diffL + delayedL * 0.5f
                apIdxL[a] = if (idxL + 1 >= bufL.size) 0 else idxL + 1
                diffL = outL

                val bufR = apR[a]
                val idxR = apIdxR[a]
                val delayedR = bufR[idxR]
                val outR = -diffR + delayedR
                bufR[idxR] = diffR + delayedR * 0.5f
                apIdxR[a] = if (idxR + 1 >= bufR.size) 0 else idxR + 1
                diffR = outR
            }

            // Smoothly fade the last 120ms of the reverb tail to silence
            val tailFade = if (f > totalFrames - (sr * 0.12).toInt()) {
                val rem = (totalFrames - f).toFloat() / (sr * 0.12f).coerceAtLeast(1f)
                rem.coerceIn(0f, 1f)
            } else {
                1f
            }

            out[f * 2] = (inL * dryGain + diffL * wetGain * tailFade).coerceIn(-1f, 1f)
            out[f * 2 + 1] = (inR * dryGain + diffR * wetGain * tailFade).coerceIn(-1f, 1f)
        }

        return PcmAudioBuffer(out, sr, 2)
    }

    fun reverseFrames(buffer: PcmAudioBuffer): PcmAudioBuffer {
        val ch = buffer.channels
        val frames = buffer.frameCount
        val out = FloatArray(buffer.samples.size)
        for (f in 0 until frames) {
            val srcFrame = frames - 1 - f
            val dstIdx = f * ch
            val srcIdx = srcFrame * ch
            for (c in 0 until ch) {
                out[dstIdx + c] = buffer.samples[srcIdx + c]
            }
        }
        return PcmAudioBuffer(out, buffer.sampleRate, ch)
    }

    /**
     * Classic sampler / turntable varispeed using Catmull-Rom 4-point cubic interpolation.
     * Speed > 1.0 speeds up and pitches up; speed < 1.0 slows down and pitches down.
     */
    fun resampleVarispeed(buffer: PcmAudioBuffer, speed: Float): PcmAudioBuffer {
        val ch = buffer.channels
        val inFrames = buffer.frameCount
        if (inFrames < 4) return buffer

        val outFrames = max(1, (inFrames / speed).roundToInt())
        val out = FloatArray(outFrames * ch)
        val src = buffer.samples

        for (outF in 0 until outFrames) {
            val pos = outF * speed.toDouble()
            val i1 = floor(pos).toInt().coerceIn(0, inFrames - 1)
            val t = (pos - i1).toFloat()
            val i0 = (i1 - 1).coerceAtLeast(0)
            val i2 = (i1 + 1).coerceAtMost(inFrames - 1)
            val i3 = (i1 + 2).coerceAtMost(inFrames - 1)

            val t2 = t * t
            val t3 = t2 * t

            for (c in 0 until ch) {
                val p0 = src[i0 * ch + c]
                val p1 = src[i1 * ch + c]
                val p2 = src[i2 * ch + c]
                val p3 = src[i3 * ch + c]

                val sample = 0.5f * (
                    (2f * p1) +
                        (-p0 + p2) * t +
                        (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                        (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                    )
                out[outF * ch + c] = sample.coerceIn(-1f, 1f)
            }
        }
        return PcmAudioBuffer(out, buffer.sampleRate, ch)
    }

    /**
     * Pitch-preserving time-stretching using WSOLA (Waveform Similarity Overlap-Add)
     * with Hann windowing and normalized cross-correlation phase alignment.
     */
    fun timeStretchWsola(buffer: PcmAudioBuffer, speed: Float): PcmAudioBuffer {
        val ch = buffer.channels
        val inFrames = buffer.frameCount
        val sr = buffer.sampleRate

        // Window ~46ms (2048 frames at 44.1kHz), 50% overlap synthesis hop
        val winSize = ((sr * 0.046).roundToInt() and 0x7FFFFFFE).coerceIn(512, 4096)
        val hopOut = winSize / 2
        if (inFrames <= winSize + 16) {
            return resampleVarispeed(buffer, speed)
        }

        val outFrames = max(winSize, (inFrames / speed).roundToInt())
        val out = FloatArray(outFrames * ch)
        val weight = FloatArray(outFrames)
        val src = buffer.samples

        // Precompute Hann window
        val hann = FloatArray(winSize) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat()
        }

        // Precompute mono energy envelope for fast cross-correlation
        val mono = FloatArray(inFrames)
        if (ch == 1) {
            System.arraycopy(src, 0, mono, 0, inFrames)
        } else {
            for (f in 0 until inFrames) {
                mono[f] = 0.5f * (src[f * ch] + src[f * ch + 1])
            }
        }

        val searchRadius = (hopOut / 2).coerceIn(64, 512)
        val corrLen = min(hopOut, 512)

        // Seed first grain
        for (i in 0 until winSize) {
            val w = hann[i]
            weight[i] += w
            for (c in 0 until ch) {
                out[i * ch + c] += src[i * ch + c] * w
            }
        }

        var prevBestInPos = 0
        var outPos = hopOut

        while (outPos + winSize <= outFrames) {
            val nominalInPos = (outPos * speed.toDouble()).roundToInt()
                .coerceIn(0, inFrames - winSize)

            // Reference segment is the natural continuation after previous grain
            val refStart = (prevBestInPos + hopOut).coerceIn(0, inFrames - corrLen)

            val searchMin = (nominalInPos - searchRadius).coerceAtLeast(0)
            val searchMax = (nominalInPos + searchRadius).coerceAtMost(inFrames - winSize)

            var bestPos = nominalInPos
            var bestScore = Float.NEGATIVE_INFINITY

            // Coarse-to-fine cross-correlation search (step 4, then refine +-4)
            var candidate = searchMin
            while (candidate <= searchMax) {
                var dot = 0f
                var norm = 1e-6f
                var k = 0
                while (k < corrLen) {
                    val a = mono[refStart + k]
                    val b = mono[candidate + k]
                    dot += a * b
                    norm += b * b
                    k += 2
                }
                val score = dot / kotlin.math.sqrt(norm)
                if (score > bestScore) {
                    bestScore = score
                    bestPos = candidate
                }
                candidate += 4
            }

            val refineMin = (bestPos - 4).coerceAtLeast(searchMin)
            val refineMax = (bestPos + 4).coerceAtMost(searchMax)
            for (cand in refineMin..refineMax) {
                var dot = 0f
                var norm = 1e-6f
                for (k in 0 until corrLen step 2) {
                    val a = mono[refStart + k]
                    val b = mono[cand + k]
                    dot += a * b
                    norm += b * b
                }
                val score = dot / kotlin.math.sqrt(norm)
                if (score > bestScore) {
                    bestScore = score
                    bestPos = cand
                }
            }

            for (i in 0 until winSize) {
                val w = hann[i]
                val dstF = outPos + i
                val srcF = bestPos + i
                weight[dstF] += w
                for (c in 0 until ch) {
                    out[dstF * ch + c] += src[srcF * ch + c] * w
                }
            }

            prevBestInPos = bestPos
            outPos += hopOut
        }

        // Normalize overlap weights cleanly
        for (f in 0 until outFrames) {
            val w = weight[f]
            if (w > 1e-4f) {
                val inv = 1f / w
                for (c in 0 until ch) {
                    out[f * ch + c] = (out[f * ch + c] * inv).coerceIn(-1f, 1f)
                }
            }
        }

        return PcmAudioBuffer(out, sr, ch)
    }

    fun resampleToRate(buffer: PcmAudioBuffer, targetSampleRate: Int): PcmAudioBuffer {
        if (buffer.sampleRate == targetSampleRate || buffer.frameCount < 4) {
            return buffer.copy(sampleRate = targetSampleRate)
        }
        val ratio = buffer.sampleRate.toFloat() / targetSampleRate.toFloat()
        val resampled = resampleVarispeed(buffer, ratio)
        return PcmAudioBuffer(resampled.samples, targetSampleRate, buffer.channels)
    }

    fun ensureChannels(buffer: PcmAudioBuffer, targetChannels: Int): PcmAudioBuffer {
        if (buffer.channels == targetChannels) return buffer
        val frames = buffer.frameCount
        return if (buffer.channels == 1 && targetChannels == 2) {
            val stereo = FloatArray(frames * 2)
            for (f in 0 until frames) {
                val v = buffer.samples[f]
                stereo[f * 2] = v
                stereo[f * 2 + 1] = v
            }
            PcmAudioBuffer(stereo, buffer.sampleRate, 2)
        } else {
            val mono = FloatArray(frames)
            for (f in 0 until frames) {
                mono[f] = 0.5f * (buffer.samples[f * 2] + buffer.samples[f * 2 + 1])
            }
            PcmAudioBuffer(mono, buffer.sampleRate, 1)
        }
    }

    /**
     * Stitches multiple processed clip segments in sequence order with repeats and optional gaps.
     */
    fun stitchSequence(
        segments: List<SequenceRenderSegment>,
        targetSampleRate: Int = 44100,
        targetChannels: Int = 2
    ): PcmAudioBuffer {
        if (segments.isEmpty()) {
            return PcmAudioBuffer(FloatArray(0), targetSampleRate, targetChannels)
        }

        val normalizedSegments = segments.map { seg ->
            val rateMatched = resampleToRate(seg.buffer, targetSampleRate)
            val chanMatched = ensureChannels(rateMatched, targetChannels)
            seg.copy(buffer = chanMatched)
        }

        var totalFrames = 0
        for (seg in normalizedSegments) {
            val repeats = seg.repeatCount.coerceIn(1, 8)
            val gapFrames = ((seg.gapMs.coerceAtLeast(0) * targetSampleRate) / 1000L).toInt()
            totalFrames += (seg.buffer.frameCount + gapFrames) * repeats
        }

        val out = FloatArray(totalFrames * targetChannels)
        var cursor = 0
        for (seg in normalizedSegments) {
            val repeats = seg.repeatCount.coerceIn(1, 8)
            val gapSamples = ((seg.gapMs.coerceAtLeast(0) * targetSampleRate) / 1000L).toInt() * targetChannels
            val segSamples = seg.buffer.samples
            for (r in 0 until repeats) {
                System.arraycopy(segSamples, 0, out, cursor, segSamples.size)
                cursor += segSamples.size + gapSamples
            }
        }
        return PcmAudioBuffer(out, targetSampleRate, targetChannels)
    }

    fun normalizePeak(buffer: PcmAudioBuffer, targetPeakDb: Float = -0.5f): PcmAudioBuffer {
        var peak = 0f
        for (s in buffer.samples) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        if (peak < 1e-5f) return buffer
        val targetLinear = 10.0.pow(targetPeakDb / 20.0).toFloat()
        val scale = targetLinear / peak
        val out = FloatArray(buffer.samples.size) { i ->
            (buffer.samples[i] * scale).coerceIn(-1f, 1f)
        }
        return PcmAudioBuffer(out, buffer.sampleRate, buffer.channels)
    }

    private fun applyGainAndSoftLimit(samples: FloatArray, gain: Float) {
        if (abs(gain - 1.0f) < 0.001f) return
        for (i in samples.indices) {
            val v = samples[i] * gain
            samples[i] = if (abs(v) > 0.92f) {
                tanh(v.toDouble()).toFloat()
            } else {
                v
            }
        }
    }

    private fun applyCosineFades(buffer: PcmAudioBuffer, fadeInMs: Int, fadeOutMs: Int) {
        val frames = buffer.frameCount
        val ch = buffer.channels
        val sr = buffer.sampleRate
        val inFrames = ((fadeInMs.coerceAtLeast(0) * sr) / 1000L).toInt().coerceAtMost(frames / 2)
        val outFrames = ((fadeOutMs.coerceAtLeast(0) * sr) / 1000L).toInt().coerceAtMost(frames / 2)

        for (f in 0 until inFrames) {
            val t = f.toFloat() / inFrames.toFloat()
            val env = sin(t * (PI / 2.0)).toFloat()
            for (c in 0 until ch) {
                buffer.samples[f * ch + c] *= env
            }
        }
        for (f in 0 until outFrames) {
            val t = f.toFloat() / outFrames.toFloat()
            val env = sin(t * (PI / 2.0)).toFloat()
            val idx = (frames - 1 - f) * ch
            for (c in 0 until ch) {
                buffer.samples[idx + c] *= env
            }
        }
    }
}
