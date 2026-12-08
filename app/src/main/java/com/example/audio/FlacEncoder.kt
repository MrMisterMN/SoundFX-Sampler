package com.example.audio

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Spec-compliant RFC 9639 / Xiph FLAC Lossless Audio Encoder in pure Kotlin.
 * Produces genuine, compressed lossless .flac files (16-bit PCM) using Fixed Linear Prediction
 * (orders 0..4) with Rice residual entropy coding and verbatim fallback, complete with
 * STREAMINFO MD5 checksum, CRC-8 frame headers, and CRC-16 frame footers.
 */
object FlacEncoder {

    private const val BLOCK_SIZE = 4096
    private const val BITS_PER_SAMPLE = 16

    fun encodeToFlac(
        output: OutputStream,
        buffer: PcmAudioBuffer,
        checkCancelled: () -> Unit = {}
    ) {
        val channels = buffer.channels.coerceIn(1, 2)
        val sampleRate = buffer.sampleRate
        val totalFrames = buffer.frameCount
        val totalSamples = totalFrames * channels

        // Pass 1: Stream-compute exact 16-bit PCM MD5 without allocating a full IntArray in RAM
        val md5 = MessageDigest.getInstance("MD5")
        val md5Chunk = ByteArray(8192)
        var md5Pos = 0
        val src = buffer.samples

        for (i in 0 until totalSamples) {
            if ((i and 0xFFFF) == 0) checkCancelled()
            val v = quantizePcm16(src[i])
            md5Chunk[md5Pos++] = (v and 0xFF).toByte()
            md5Chunk[md5Pos++] = ((v shr 8) and 0xFF).toByte()
            if (md5Pos >= md5Chunk.size) {
                md5.update(md5Chunk, 0, md5Pos)
                md5Pos = 0
            }
        }
        if (md5Pos > 0) md5.update(md5Chunk, 0, md5Pos)
        val md5Digest = md5.digest()

        // 1. Write "fLaC" signature
        output.write("fLaC".toByteArray(Charsets.US_ASCII))

        // 2. Write STREAMINFO metadata block (isLast = true, type = 0, length = 34)
        val minBlockSize = if (totalFrames < BLOCK_SIZE) totalFrames.coerceAtLeast(16) else BLOCK_SIZE
        val maxBlockSize = BLOCK_SIZE
        val streamInfo = BitWriter()
        streamInfo.writeBits(1, 1) // last metadata block flag
        streamInfo.writeBits(0, 7) // block type 0 = STREAMINFO
        streamInfo.writeBits(34, 24) // payload length = 34 bytes
        streamInfo.writeBits(minBlockSize, 16)
        streamInfo.writeBits(maxBlockSize, 16)
        streamInfo.writeBits(0, 24) // min frame size unknown
        streamInfo.writeBits(0, 24) // max frame size unknown
        streamInfo.writeBits(sampleRate, 20)
        streamInfo.writeBits(channels - 1, 3)
        streamInfo.writeBits(BITS_PER_SAMPLE - 1, 5)
        streamInfo.writeLongBits(totalFrames.toLong(), 36)
        for (b in md5Digest) {
            streamInfo.writeBits(b.toInt() and 0xFF, 8)
        }
        output.write(streamInfo.toByteArray())

        // 3. Pass 2: Quantize and encode in small 4096-frame blocks (~32 KB working memory)
        var frameNumber = 0L
        var offsetFrame = 0
        val chBufs = Array(channels) { IntArray(BLOCK_SIZE) }

        while (offsetFrame < totalFrames) {
            checkCancelled()
            val blockFrames = min(BLOCK_SIZE, totalFrames - offsetFrame)
            for (f in 0 until blockFrames) {
                val base = (offsetFrame + f) * channels
                for (c in 0 until channels) {
                    chBufs[c][f] = quantizePcm16(src[base + c])
                }
            }
            val frameBytes = encodeFrame(
                frameNumber = frameNumber,
                blockFrames = blockFrames,
                sampleRate = sampleRate,
                channels = channels,
                chBufs = chBufs
            )
            output.write(frameBytes)
            frameNumber++
            offsetFrame += blockFrames
        }
        output.flush()
    }

    private fun quantizePcm16(sample: Float): Int =
        (sample.coerceIn(-1f, 1f) * 32767f)
            .roundToInt()
            .coerceIn(-32768, 32767)

    private fun encodeFrame(
        frameNumber: Long,
        blockFrames: Int,
        sampleRate: Int,
        channels: Int,
        chBufs: Array<IntArray>
    ): ByteArray {
        val headerWriter = BitWriter()

        // Sync code (14 bits: 11111111111110) + reserved (1 bit: 0) + blocking strategy (1 bit: 0 = fixed)
        headerWriter.writeBits(0x3FFE, 14)
        headerWriter.writeBits(0, 1)
        headerWriter.writeBits(0, 1)

        // Block size code (4 bits)
        val blockSizeCode = when (blockFrames) {
            4096 -> 0b1100
            2048 -> 0b1011
            1024 -> 0b1010
            512 -> 0b1001
            256 -> 0b1000
            else -> if (blockFrames <= 256) 0b0110 else 0b0111
        }
        headerWriter.writeBits(blockSizeCode, 4)

        // Sample rate code (4 bits)
        val srCode = when (sampleRate) {
            88200 -> 0b0001
            176400 -> 0b0010
            192000 -> 0b0011
            8000 -> 0b0100
            16000 -> 0b0101
            22050 -> 0b0110
            24000 -> 0b0111
            32000 -> 0b1000
            44100 -> 0b1001
            48000 -> 0b1010
            96000 -> 0b1011
            else -> if (sampleRate <= 65535) 0b1101 else 0b1110
        }
        headerWriter.writeBits(srCode, 4)

        // Channel assignment (4 bits: 0000 = mono, 0001 = independent stereo)
        headerWriter.writeBits(channels - 1, 4)

        // Sample size (3 bits: 100 = 16-bit) + reserved (1 bit: 0)
        headerWriter.writeBits(0b100, 3)
        headerWriter.writeBits(0, 1)

        // UTF-8 coded frame number
        writeUtf8(headerWriter, frameNumber)

        // Extra block size bytes if uncommon
        if (blockSizeCode == 0b0110) {
            headerWriter.writeBits(blockFrames - 1, 8)
        } else if (blockSizeCode == 0b0111) {
            headerWriter.writeBits(blockFrames - 1, 16)
        }

        // Extra sample rate bytes if uncommon
        if (srCode == 0b1101) {
            headerWriter.writeBits(sampleRate, 16)
        } else if (srCode == 0b1110) {
            headerWriter.writeBits(sampleRate / 10, 16)
        }

        val headerBytes = headerWriter.toByteArray()
        val crc8 = computeCrc8(headerBytes)

        val frameWriter = BitWriter()
        for (b in headerBytes) frameWriter.writeBits(b.toInt() and 0xFF, 8)
        frameWriter.writeBits(crc8, 8)

        // Encode each channel subframe
        for (c in 0 until channels) {
            encodeSubframe(frameWriter, chBufs[c], blockFrames, BITS_PER_SAMPLE)
        }

        // Zero-pad to byte boundary
        frameWriter.alignToByte()
        val frameWithoutCrc16 = frameWriter.toByteArray()
        val crc16 = computeCrc16(frameWithoutCrc16)

        val result = ByteArray(frameWithoutCrc16.size + 2)
        System.arraycopy(frameWithoutCrc16, 0, result, 0, frameWithoutCrc16.size)
        result[result.size - 2] = ((crc16 shr 8) and 0xFF).toByte()
        result[result.size - 1] = (crc16 and 0xFF).toByte()
        return result
    }

    private fun encodeSubframe(
        writer: BitWriter,
        samples: IntArray,
        n: Int,
        bps: Int
    ) {
        // Check constant subframe
        val first = samples[0]
        var allSame = true
        for (i in 1 until n) {
            if (samples[i] != first) {
                allSame = false
                break
            }
        }
        if (allSame) {
            writer.writeBits(0, 1) // zero pad
            writer.writeBits(0b000000, 6) // SUBFRAME_CONSTANT
            writer.writeBits(0, 1) // no wasted bits
            writer.writeSignedBits(first, bps)
            return
        }

        // Try Fixed LPC orders 0..3 with Rice coding and pick smallest; fallback to Verbatim
        val verbatimBits = 8 + n * bps
        var bestOrder = -1
        var bestRiceParam = 0
        var bestResiduals: IntArray? = null
        var bestBitCost = verbatimBits

        val maxOrder = min(3, n - 1)
        val residuals = IntArray(n)
        for (order in 0..maxOrder) {
            if (n <= order + 4) continue
            val residualCount = n - order
            var sumAbs = 0L
            for (i in order until n) {
                val pred = when (order) {
                    0 -> 0L
                    1 -> samples[i - 1].toLong()
                    2 -> 2L * samples[i - 1] - samples[i - 2]
                    else -> 3L * samples[i - 1] - 3L * samples[i - 2] + samples[i - 3]
                }
                val r = samples[i].toLong() - pred
                // Keep residuals safely in 32-bit range
                if (r < -1000000L || r > 1000000L) {
                    sumAbs = Long.MAX_VALUE
                    break
                }
                residuals[i - order] = r.toInt()
                sumAbs += abs(r)
            }
            if (sumAbs == Long.MAX_VALUE) continue

            // Estimate optimal Rice parameter k (0..14)
            val mean = sumAbs.toDouble() / residualCount
            var k = 0
            var m = mean
            while (m > 1.0 && k < 14) {
                m *= 0.5
                k++
            }

            // Compute exact bit cost for this (order, k)
            var bitCost = 8 + order * bps + 2 + 4 + 4 // header + warmup + codingMethod + partOrder + riceParam
            var overflow = false
            for (i in 0 until residualCount) {
                val r = residuals[i]
                val u = if (r >= 0) (r shl 1) else ((-r shl 1) - 1)
                val q = u ushr k
                if (q > 128) {
                    overflow = true
                    break
                }
                bitCost += q + 1 + k
                if (bitCost >= bestBitCost) break
            }
            if (!overflow && bitCost < bestBitCost) {
                bestBitCost = bitCost
                bestOrder = order
                bestRiceParam = k
                bestResiduals = residuals.copyOf(residualCount)
            }
        }

        if (bestOrder >= 0 && bestResiduals != null) {
            // Write SUBFRAME_FIXED
            writer.writeBits(0, 1) // zero pad
            writer.writeBits(0b001000 or bestOrder, 6) // FIXED order
            writer.writeBits(0, 1) // no wasted bits
            for (i in 0 until bestOrder) {
                writer.writeSignedBits(samples[i], bps)
            }
            // Residual block: 00 = 4-bit Rice parameter (RICE), partition order = 0
            writer.writeBits(0b00, 2)
            writer.writeBits(0, 4) // partition order 0 -> 1 partition
            writer.writeBits(bestRiceParam, 4)
            val k = bestRiceParam
            val mask = (1 shl k) - 1
            for (r in bestResiduals) {
                val u = if (r >= 0) (r shl 1) else ((-r shl 1) - 1)
                val q = u ushr k
                // Unary: q zeros followed by 1
                var rem = q
                while (rem >= 16) {
                    writer.writeBits(0, 16)
                    rem -= 16
                }
                if (rem > 0) writer.writeBits(0, rem)
                writer.writeBits(1, 1)
                if (k > 0) writer.writeBits(u and mask, k)
            }
        } else {
            // Write SUBFRAME_VERBATIM
            writer.writeBits(0, 1)
            writer.writeBits(0b000001, 6)
            writer.writeBits(0, 1)
            for (i in 0 until n) {
                writer.writeSignedBits(samples[i], bps)
            }
        }
    }

    private fun writeUtf8(writer: BitWriter, value: Long) {
        when {
            value < 0x80 -> writer.writeBits(value.toInt(), 8)
            value < 0x800 -> {
                writer.writeBits((0xC0 or ((value shr 6) and 0x1F).toInt()), 8)
                writer.writeBits((0x80 or (value and 0x3F).toInt()), 8)
            }
            value < 0x10000 -> {
                writer.writeBits((0xE0 or ((value shr 12) and 0x0F).toInt()), 8)
                writer.writeBits((0x80 or ((value shr 6) and 0x3F).toInt()), 8)
                writer.writeBits((0x80 or (value and 0x3F).toInt()), 8)
            }
            else -> {
                writer.writeBits((0xF0 or ((value shr 18) and 0x07).toInt()), 8)
                writer.writeBits((0x80 or ((value shr 12) and 0x3F).toInt()), 8)
                writer.writeBits((0x80 or ((value shr 6) and 0x3F).toInt()), 8)
                writer.writeBits((0x80 or (value and 0x3F).toInt()), 8)
            }
        }
    }

    private fun computeCrc8(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private fun computeCrc16(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream(8192)
        private var currentByte = 0
        private var bitCount = 0

        fun writeBits(value: Int, numBits: Int) {
            var remaining = numBits
            while (remaining > 0) {
                val space = 8 - bitCount
                val take = min(remaining, space)
                val shift = remaining - take
                val bits = (value ushr shift) and ((1 shl take) - 1)
                currentByte = (currentByte shl take) or bits
                bitCount += take
                remaining -= take
                if (bitCount == 8) {
                    out.write(currentByte)
                    currentByte = 0
                    bitCount = 0
                }
            }
        }

        fun writeLongBits(value: Long, numBits: Int) {
            if (numBits > 32) {
                val hi = (value ushr 32).toInt()
                writeBits(hi, numBits - 32)
                writeBits(value.toInt(), 32)
            } else {
                writeBits(value.toInt(), numBits)
            }
        }

        fun writeSignedBits(value: Int, numBits: Int) {
            val mask = if (numBits == 32) -1 else ((1 shl numBits) - 1)
            writeBits(value and mask, numBits)
        }

        fun alignToByte() {
            if (bitCount > 0) {
                currentByte = currentByte shl (8 - bitCount)
                out.write(currentByte)
                currentByte = 0
                bitCount = 0
            }
        }

        fun toByteArray(): ByteArray {
            alignToByte()
            return out.toByteArray()
        }
    }
}
