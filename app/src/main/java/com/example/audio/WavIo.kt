package com.example.audio

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

data class WavHeader(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val audioFormat: Int, // 1 = PCM, 3 = IEEE Float
    val dataOffset: Long,
    val dataSizeBytes: Long
) {
    val bytesPerSample: Int get() = (bitsPerSample / 8).coerceAtLeast(1)
    val bytesPerFrame: Int get() = bytesPerSample * channels
    val frameCount: Long get() = if (bytesPerFrame > 0) dataSizeBytes / bytesPerFrame else 0L
    val durationMs: Long get() = if (sampleRate > 0) (frameCount * 1000L) / sampleRate else 0L
}

data class PcmAudioBuffer(
    val samples: FloatArray, // Interleaved -1.0f..1.0f
    val sampleRate: Int,
    val channels: Int
) {
    val frameCount: Int get() = if (channels > 0) samples.size / channels else 0
    val durationMs: Long get() = if (sampleRate > 0) (frameCount * 1000L) / sampleRate else 0L
}

object WavIo {

    fun isRiffWav(file: File): Boolean {
        if (!file.exists() || file.length() < 44) return false
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            return riff == "RIFF" && wave == "WAVE"
        }
    }

    fun readWavHeader(file: File): WavHeader {
        RandomAccessFile(file, "r").use { raf ->
            val riffHeader = ByteArray(12)
            raf.readFully(riffHeader)
            val riff = String(riffHeader, 0, 4, Charsets.US_ASCII)
            val wave = String(riffHeader, 8, 4, Charsets.US_ASCII)
            require(riff == "RIFF" && wave == "WAVE") { "Not a valid RIFF WAVE file" }

            var audioFormat = 1
            var channels = 2
            var sampleRate = 44100
            var bitsPerSample = 16
            var foundFmt = false
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHead = ByteArray(8)
            while (raf.filePointer + 8 <= raf.length()) {
                raf.readFully(chunkHead)
                val chunkId = String(chunkHead, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHead, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL

                when (chunkId) {
                    "fmt " -> {
                        val fmtBytes = ByteArray(min(chunkSize, 40L).toInt())
                        raf.readFully(fmtBytes)
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                        if (audioFormat == 0xFFFE && fmtBytes.size >= 26) {
                            // WAVE_FORMAT_EXTENSIBLE: subFormat first 2 bytes at offset 24
                            audioFormat = ByteBuffer.wrap(fmtBytes, 24, 2)
                                .order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                        }
                        val remaining = chunkSize - fmtBytes.size
                        if (remaining > 0) raf.seek(raf.filePointer + remaining)
                        foundFmt = true
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = min(chunkSize, raf.length() - dataOffset)
                        break
                    }
                    else -> {
                        val nextPos = raf.filePointer + chunkSize + (chunkSize and 1L)
                        if (nextPos > raf.length()) break
                        raf.seek(nextPos)
                    }
                }
            }

            require(foundFmt && dataOffset >= 0L) { "Missing fmt or data chunk in WAV file" }
            return WavHeader(
                sampleRate = sampleRate.coerceAtLeast(8000),
                channels = channels.coerceIn(1, 8),
                bitsPerSample = bitsPerSample,
                audioFormat = audioFormat,
                dataOffset = dataOffset,
                dataSizeBytes = dataSize
            )
        }
    }

    /**
     * Streams a time slice [startMs, endMs] from [srcFile] directly to a self-contained 16-bit PCM WAV
     * [dstFile] using small 64KB chunks, avoiding full-slice float array allocation in RAM.
     */
    fun streamCopyPcmSliceToWav(
        srcFile: File,
        dstFile: File,
        startMs: Long,
        endMs: Long
    ): WavHeader {
        val header = readWavHeader(srcFile)
        val totalFrames = header.frameCount
        val startFrame = ((startMs * header.sampleRate) / 1000L).coerceIn(0L, totalFrames)
        val endFrame = ((endMs * header.sampleRate) / 1000L).coerceIn(startFrame, totalFrames)
        val framesToCopy = (endFrame - startFrame).coerceAtLeast(0L)
        require(framesToCopy > 0L) { "Selected sample region is too short." }

        val outChannels = header.channels.coerceIn(1, 2)
        val outDataSizeBytes = framesToCopy * outChannels * 2L
        val srcByteOffset = header.dataOffset + startFrame * header.bytesPerFrame
        var remainingSrcBytes = framesToCopy * header.bytesPerFrame

        java.io.BufferedOutputStream(java.io.FileOutputStream(dstFile), 65536).use { out ->
            writeWavHeader(out, header.sampleRate, outChannels, 16, outDataSizeBytes)
            RandomAccessFile(srcFile, "r").use { raf ->
                raf.seek(srcByteOffset)
                if (header.audioFormat == 1 && header.bitsPerSample == 16 && header.channels in 1..2) {
                    val buf = ByteArray(65536)
                    while (remainingSrcBytes > 0L) {
                        val toRead = min(buf.size.toLong(), remainingSrcBytes).toInt()
                        val r = raf.read(buf, 0, toRead)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        remainingSrcBytes -= r
                    }
                } else {
                    val chunkFrames = 4096
                    val inBuf = ByteArray(chunkFrames * header.bytesPerFrame)
                    val floatBuf = FloatArray(chunkFrames * header.channels)
                    val outBuf = ByteArray(chunkFrames * outChannels * 2)
                    while (remainingSrcBytes > 0L) {
                        val want = min(inBuf.size.toLong(), remainingSrcBytes).toInt()
                        val aligned = (want / header.bytesPerFrame) * header.bytesPerFrame
                        if (aligned <= 0) break
                        var got = 0
                        while (got < aligned) {
                            val r = raf.read(inBuf, got, aligned - got)
                            if (r <= 0) break
                            got += r
                        }
                        if (got <= 0) break
                        remainingSrcBytes -= got
                        val framesRead = got / header.bytesPerFrame
                        decodeRawBytesToFloat(
                            raw = inBuf,
                            byteLength = framesRead * header.bytesPerFrame,
                            audioFormat = header.audioFormat,
                            bitsPerSample = header.bitsPerSample,
                            out = floatBuf
                        )
                        val bytesWritten = encodeFloatDownmixToPcm16(
                            floatBuf = floatBuf,
                            frames = framesRead,
                            srcChannels = header.channels,
                            outChannels = outChannels,
                            outBytes = outBuf
                        )
                        out.write(outBuf, 0, bytesWritten)
                    }
                }
            }
            out.flush()
        }

        return WavHeader(
            sampleRate = header.sampleRate,
            channels = outChannels,
            bitsPerSample = 16,
            audioFormat = 1,
            dataOffset = 44L,
            dataSizeBytes = outDataSizeBytes
        )
    }

    /**
     * Downmixes 1..8 channel float frames into mono or stereo little-endian 16-bit PCM bytes.
     * For 5.1 (6-channel) input, mixes Front L/R + 0.707*Center + 0.707*Surrounds cleanly.
     */
    fun encodeFloatDownmixToPcm16(
        floatBuf: FloatArray,
        frames: Int,
        srcChannels: Int,
        outChannels: Int,
        outBytes: ByteArray
    ): Int {
        var pos = 0
        for (f in 0 until frames) {
            val base = f * srcChannels
            if (outChannels == 1) {
                var sum = 0f
                for (c in 0 until srcChannels) sum += floatBuf[base + c]
                val v = ((sum / srcChannels).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                outBytes[pos++] = (v and 0xFF).toByte()
                outBytes[pos++] = ((v shr 8) and 0xFF).toByte()
            } else {
                val (l, r) = downmixFrameToStereo(floatBuf, base, srcChannels)
                val v0 = (l.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                val v1 = (r.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                outBytes[pos++] = (v0 and 0xFF).toByte()
                outBytes[pos++] = ((v0 shr 8) and 0xFF).toByte()
                outBytes[pos++] = (v1 and 0xFF).toByte()
                outBytes[pos++] = ((v1 shr 8) and 0xFF).toByte()
            }
        }
        return pos
    }

    fun downmixFrameToStereo(samples: FloatArray, base: Int, srcChannels: Int): Pair<Float, Float> {
        return when {
            srcChannels <= 1 -> {
                val m = samples[base]
                m to m
            }
            srcChannels == 2 -> samples[base] to samples[base + 1]
            srcChannels == 6 -> {
                // Standard 5.1 order: L, R, C, LFE, Ls, Rs
                val l = samples[base]
                val r = samples[base + 1]
                val c = samples[base + 2]
                val ls = samples[base + 4]
                val rs = samples[base + 5]
                val scale = 0.58f
                ((l + 0.7071f * c + 0.7071f * ls) * scale) to ((r + 0.7071f * c + 0.7071f * rs) * scale)
            }
            else -> {
                var sumL = 0f
                var sumR = 0f
                var countL = 0
                var countR = 0
                for (ch in 0 until srcChannels) {
                    val v = samples[base + ch]
                    when {
                        ch == 2 && srcChannels >= 3 -> {
                            sumL += 0.7071f * v
                            sumR += 0.7071f * v
                            countL++
                            countR++
                        }
                        ch % 2 == 0 -> {
                            sumL += v
                            countL++
                        }
                        else -> {
                            sumR += v
                            countR++
                        }
                    }
                }
                val l = if (countL > 0) sumL / countL else 0f
                val r = if (countR > 0) sumR / countR else 0f
                l to r
            }
        }
    }

    /**
     * Reads a slice [startMs, endMs] from a working WAV file into normalized FloatArray [-1f, 1f].
     * Multichannel (>2ch) files are downmixed cleanly to stereo.
     */
    fun readPcmSliceAsFloat(file: File, startMs: Long, endMs: Long): PcmAudioBuffer {
        val header = readWavHeader(file)
        val totalFrames = header.frameCount
        val startFrame = ((startMs * header.sampleRate) / 1000L).coerceIn(0L, totalFrames)
        val endFrame = ((endMs * header.sampleRate) / 1000L).coerceIn(startFrame, totalFrames)
        val framesToRead = (endFrame - startFrame).toInt().coerceAtLeast(0)
        val outChannels = header.channels.coerceIn(1, 2)
        if (framesToRead == 0) {
            return PcmAudioBuffer(FloatArray(0), header.sampleRate, outChannels)
        }

        val byteOffset = header.dataOffset + startFrame * header.bytesPerFrame
        val bytesToRead = framesToRead * header.bytesPerFrame
        val raw = ByteArray(bytesToRead)

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(byteOffset)
            var totalRead = 0
            while (totalRead < bytesToRead) {
                val r = raf.read(raw, totalRead, bytesToRead - totalRead)
                if (r <= 0) break
                totalRead += r
            }
        }

        val sampleCount = framesToRead * header.channels
        val decoded = FloatArray(sampleCount)
        decodeRawBytesToFloat(
            raw = raw,
            byteLength = bytesToRead,
            audioFormat = header.audioFormat,
            bitsPerSample = header.bitsPerSample,
            out = decoded
        )
        if (header.channels <= 2) {
            return PcmAudioBuffer(decoded, header.sampleRate, header.channels)
        }
        val stereo = FloatArray(framesToRead * 2)
        for (f in 0 until framesToRead) {
            val (l, r) = downmixFrameToStereo(decoded, f * header.channels, header.channels)
            stereo[f * 2] = l.coerceIn(-1f, 1f)
            stereo[f * 2 + 1] = r.coerceIn(-1f, 1f)
        }
        return PcmAudioBuffer(stereo, header.sampleRate, 2)
    }

    fun decodeRawBytesToFloat(
        raw: ByteArray,
        byteLength: Int,
        audioFormat: Int,
        bitsPerSample: Int,
        out: FloatArray
    ): Int {
        val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
        val count = min(out.size, byteLength / bytesPerSample)
        when {
            audioFormat == 3 && bitsPerSample == 32 -> {
                val bb = ByteBuffer.wrap(raw, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    out[i] = bb.float.coerceIn(-1f, 1f)
                }
            }
            bitsPerSample == 16 -> {
                var idx = 0
                for (i in 0 until count) {
                    val lo = raw[idx].toInt() and 0xFF
                    val hi = raw[idx + 1].toInt()
                    val s = (hi shl 8) or lo
                    out[i] = (s / 32768f).coerceIn(-1f, 1f)
                    idx += 2
                }
            }
            bitsPerSample == 24 -> {
                var idx = 0
                for (i in 0 until count) {
                    val b0 = raw[idx].toInt() and 0xFF
                    val b1 = raw[idx + 1].toInt() and 0xFF
                    val b2 = raw[idx + 2].toInt() // sign-extended
                    val s = (b2 shl 16) or (b1 shl 8) or b0
                    out[i] = (s / 8388608f).coerceIn(-1f, 1f)
                    idx += 3
                }
            }
            bitsPerSample == 32 -> {
                val bb = ByteBuffer.wrap(raw, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    out[i] = (bb.int / 2147483648.0).toFloat().coerceIn(-1f, 1f)
                }
            }
            bitsPerSample == 8 -> {
                for (i in 0 until count) {
                    val u = raw[i].toInt() and 0xFF
                    out[i] = ((u - 128) / 128f).coerceIn(-1f, 1f)
                }
            }
        }
        return count
    }

    /**
     * Streams a working 16-bit WAV file in small chunks to compute normalized waveform peaks.
     */
    fun computeWaveformPeaksFromWav(file: File, numBins: Int = 240): List<Float> {
        val header = readWavHeader(file)
        if (header.frameCount <= 0L) return List(numBins) { 0.05f }

        val peaks = FloatArray(numBins)
        val framesPerBin = max(1.0, header.frameCount.toDouble() / numBins)
        val bytesPerFrame = header.bytesPerFrame
        val chunkFrames = 4096
        val buf = ByteArray(chunkFrames * bytesPerFrame)
        val floatBuf = FloatArray(chunkFrames * header.channels)

        var globalFrame = 0L
        BufferedInputStream(FileInputStream(file), 65536).use { bis ->
            var skipped = 0L
            while (skipped < header.dataOffset) {
                val s = bis.skip(header.dataOffset - skipped)
                if (s <= 0) break
                skipped += s
            }

            var remainingBytes = header.dataSizeBytes
            while (remainingBytes > 0) {
                val toRead = min(buf.size.toLong(), remainingBytes).toInt()
                val alignedToRead = (toRead / bytesPerFrame) * bytesPerFrame
                if (alignedToRead <= 0) break
                var got = 0
                while (got < alignedToRead) {
                    val r = bis.read(buf, got, alignedToRead - got)
                    if (r <= 0) break
                    got += r
                }
                if (got <= 0) break
                remainingBytes -= got

                val framesRead = got / bytesPerFrame
                decodeRawBytesToFloat(
                    raw = buf,
                    byteLength = framesRead * bytesPerFrame,
                    audioFormat = header.audioFormat,
                    bitsPerSample = header.bitsPerSample,
                    out = floatBuf
                )

                val ch = header.channels
                for (f in 0 until framesRead) {
                    val bin = ((globalFrame + f) / framesPerBin).toInt().coerceIn(0, numBins - 1)
                    var amp = 0f
                    for (c in 0 until ch) {
                        val a = abs(floatBuf[f * ch + c])
                        if (a > amp) amp = a
                    }
                    if (amp > peaks[bin]) peaks[bin] = amp
                }
                globalFrame += framesRead
            }
        }

        val maxPeak = peaks.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f
        return peaks.map { (it / maxPeak).coerceIn(0.04f, 1f) }
    }

    /**
     * Computes high-resolution waveform peaks for a specific [startMs, endMs] window directly
     * from a working WAV file so zooming in up to 32x reveals sample-accurate transients.
     */
    fun computeRegionWaveformPeaksFromWav(
        file: File,
        startMs: Long,
        endMs: Long,
        numBins: Int = 140
    ): List<Float> {
        if (!file.exists()) return List(numBins) { 0.05f }
        val header = readWavHeader(file)
        if (header.frameCount <= 0L) return List(numBins) { 0.05f }

        val startFrame = ((startMs * header.sampleRate) / 1000L).coerceIn(0L, header.frameCount)
        val endFrame = ((endMs * header.sampleRate) / 1000L).coerceIn(startFrame + 1L, header.frameCount)
        val regionFrames = (endFrame - startFrame).coerceAtLeast(1L)

        val peaks = FloatArray(numBins)
        val framesPerBin = max(1.0, regionFrames.toDouble() / numBins)
        val bytesPerFrame = header.bytesPerFrame
        val chunkFrames = 4096
        val buf = ByteArray(chunkFrames * bytesPerFrame)
        val floatBuf = FloatArray(chunkFrames * header.channels)

        val startByteOffset = header.dataOffset + startFrame * bytesPerFrame
        var remainingBytes = regionFrames * bytesPerFrame
        var localFrame = 0L

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(startByteOffset)
            while (remainingBytes > 0L) {
                val toRead = min(buf.size.toLong(), remainingBytes).toInt()
                val alignedToRead = (toRead / bytesPerFrame) * bytesPerFrame
                if (alignedToRead <= 0) break
                var got = 0
                while (got < alignedToRead) {
                    val r = raf.read(buf, got, alignedToRead - got)
                    if (r <= 0) break
                    got += r
                }
                if (got <= 0) break
                remainingBytes -= got

                val framesRead = got / bytesPerFrame
                decodeRawBytesToFloat(
                    raw = buf,
                    byteLength = framesRead * bytesPerFrame,
                    audioFormat = header.audioFormat,
                    bitsPerSample = header.bitsPerSample,
                    out = floatBuf
                )

                val ch = header.channels
                for (f in 0 until framesRead) {
                    val bin = ((localFrame + f) / framesPerBin).toInt().coerceIn(0, numBins - 1)
                    var amp = 0f
                    for (c in 0 until ch) {
                        val a = abs(floatBuf[f * ch + c])
                        if (a > amp) amp = a
                    }
                    if (amp > peaks[bin]) peaks[bin] = amp
                }
                localFrame += framesRead
            }
        }

        val maxPeak = peaks.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f
        return peaks.map { (it / maxPeak).coerceIn(0.04f, 1f) }
    }

    fun computeWaveformPeaksFromFloat(
        samples: FloatArray,
        channels: Int,
        numBins: Int = 80
    ): List<Float> {
        val frameCount = if (channels > 0) samples.size / channels else 0
        if (frameCount <= 0) return List(numBins) { 0.05f }

        val peaks = FloatArray(numBins)
        val framesPerBin = max(1.0, frameCount.toDouble() / numBins)
        for (f in 0 until frameCount) {
            val bin = (f / framesPerBin).toInt().coerceIn(0, numBins - 1)
            var amp = 0f
            for (c in 0 until channels) {
                val a = abs(samples[f * channels + c])
                if (a > amp) amp = a
            }
            if (amp > peaks[bin]) peaks[bin] = amp
        }
        val maxPeak = peaks.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f
        return peaks.map { (it / maxPeak).coerceIn(0.05f, 1f) }
    }

    fun writeWavHeader(
        output: OutputStream,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        dataSizeBytes: Long
    ) {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val riffSize = (36L + dataSizeBytes).coerceAtMost(0xFFFFFFFFL).toInt()
        val dataChunkSize = dataSizeBytes.coerceAtMost(0xFFFFFFFFL).toInt()

        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(riffSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16) // PCM fmt chunk size
        bb.putShort(1) // PCM format
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(byteRate)
        bb.putShort(blockAlign.toShort())
        bb.putShort(bitsPerSample.toShort())
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataChunkSize)
        output.write(bb.array())
    }

    fun patchWavHeaderSizes(file: File, sampleRate: Int, channels: Int, bitsPerSample: Int, dataSizeBytes: Long) {
        val headerBuf = java.io.ByteArrayOutputStream(44)
        writeWavHeader(headerBuf, sampleRate, channels, bitsPerSample, dataSizeBytes)
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(headerBuf.toByteArray())
        }
    }

    fun writeWav16(output: OutputStream, buffer: PcmAudioBuffer) {
        val dataSize = buffer.samples.size.toLong() * 2L
        writeWavHeader(output, buffer.sampleRate, buffer.channels, 16, dataSize)
        val chunk = ByteArray(8192)
        var pos = 0
        for (s in buffer.samples) {
            val clamped = s.coerceIn(-1f, 1f)
            val v = (clamped * 32767f).roundToInt().coerceIn(-32768, 32767)
            chunk[pos++] = (v and 0xFF).toByte()
            chunk[pos++] = ((v shr 8) and 0xFF).toByte()
            if (pos >= chunk.size) {
                output.write(chunk, 0, pos)
                pos = 0
            }
        }
        if (pos > 0) output.write(chunk, 0, pos)
        output.flush()
    }

    /**
     * Writes studio-master 24-bit signed little-endian PCM WAV with subtle TPDF dithering.
     */
    fun writeWav24(output: OutputStream, buffer: PcmAudioBuffer) {
        val dataSize = buffer.samples.size.toLong() * 3L
        writeWavHeader(output, buffer.sampleRate, buffer.channels, 24, dataSize)
        val chunk = ByteArray(12288) // multiple of 3
        val rng = Random(42)
        var pos = 0
        for (s in buffer.samples) {
            val clamped = s.coerceIn(-1f, 1f)
            val dither = (rng.nextFloat() - rng.nextFloat()) * 0.5f
            val v = (clamped * 8388607f + dither).roundToInt().coerceIn(-8388608, 8388607)
            chunk[pos++] = (v and 0xFF).toByte()
            chunk[pos++] = ((v shr 8) and 0xFF).toByte()
            chunk[pos++] = ((v shr 16) and 0xFF).toByte()
            if (pos >= chunk.size) {
                output.write(chunk, 0, pos)
                pos = 0
            }
        }
        if (pos > 0) output.write(chunk, 0, pos)
        output.flush()
    }

    fun calculateRmsDb(samples: FloatArray): Float {
        if (samples.isEmpty()) return -96f
        var sumSq = 0.0
        for (s in samples) sumSq += (s * s).toDouble()
        val rms = sqrt(sumSq / samples.size)
        return if (rms < 1e-6) -96f else (20.0 * kotlin.math.log10(rms)).toFloat()
    }
}
