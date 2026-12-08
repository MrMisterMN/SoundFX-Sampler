package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

data class DecodedTrackResult(
    val title: String,
    val sourceFormat: String,
    val workingWavPath: String,
    val sampleRate: Int,
    val channels: Int,
    val durationMs: Long,
    val waveformPeaks: List<Float>
)

class AudioDecoderEngine(private val context: Context) {

    private val tracksDir: File
        get() = File(context.filesDir, "tracks").apply { mkdirs() }

    /**
     * Imports an MP3, MP4/M4A, WAV, or FLAC audio file via ContentResolver URI and decodes it
     * to a sample-accurate internal 16-bit PCM WAV file + waveform peaks.
     * Streams directly from the URI to avoid doubling peak disk usage on 3–10 minute songs,
     * falling back to a temporary cache file only for non-seekable document providers.
     */
    suspend fun importFromUri(uri: Uri): DecodedTrackResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "Imported Track"
        val cleanTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
        val ext = displayName.substringAfterLast('.', "").uppercase()
        val mime = context.contentResolver.getType(uri).orEmpty()
        val sourceFormat = inferFormatLabel(ext, mime)

        val workingWav = File(tracksDir, "track_${UUID.randomUUID()}.wav")
        var tempFile: File? = null

        try {
            val isWav = isUriRiffWav(uri)
            val resultInfo: DecodedStats = if (isWav) {
                // Single-pass streaming WAV decode directly from ContentResolver (zero temp copy)
                decodeWavStreamFromUri(uri, workingWav) ?: run {
                    val tmp = copyUriToTempFile(uri).also { tempFile = it }
                    decodeWavDirect(tmp, workingWav)
                }
            } else {
                // Direct MediaExtractor URI decode (zero temp copy for MP3/MP4/FLAC)
                runCatching {
                    decodeWithMediaCodec(
                        setDataSource = { it.setDataSource(context, uri, null) },
                        dstWav = workingWav
                    )
                }.getOrElse {
                    // Fallback for virtual/non-seekable content providers
                    if (workingWav.exists()) workingWav.delete()
                    val tmp = copyUriToTempFile(uri).also { tempFile = it }
                    decodeWithMediaCodec(
                        setDataSource = { it.setDataSource(tmp.absolutePath) },
                        dstWav = workingWav
                    )
                }
            }

            val peaks = WavIo.computeWaveformPeaksFromWav(workingWav, numBins = 600)
            DecodedTrackResult(
                title = cleanTitle,
                sourceFormat = sourceFormat,
                workingWavPath = workingWav.absolutePath,
                sampleRate = resultInfo.sampleRate,
                channels = resultInfo.channels,
                durationMs = resultInfo.durationMs,
                waveformPeaks = peaks
            )
        } catch (t: Throwable) {
            if (workingWav.exists()) workingWav.delete()
            throw t
        } finally {
            tempFile?.let { if (it.exists()) it.delete() }
        }
    }

    private fun isUriRiffWav(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(12)
                var got = 0
                while (got < 12) {
                    val r = input.read(header, got, 12 - got)
                    if (r <= 0) break
                    got += r
                }
                if (got < 12) return@use false
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                riff == "RIFF" && wave == "WAVE"
            } ?: false
        }.getOrDefault(false)
    }

    private fun copyUriToTempFile(uri: Uri): File {
        val tmp = File(context.cacheDir, "import_${UUID.randomUUID()}.tmp")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 65536)
            }
        } ?: throw IllegalStateException("Could not open selected audio file.")
        return tmp
    }

    /**
     * Streams a standard RIFF WAVE directly from a ContentResolver InputStream into [dstWav]
     * without creating a duplicate temp file. Returns null if the file uses a compressed WAV codec
     * or non-standard chunk order, triggering the fallback path.
     */
    private fun decodeWavStreamFromUri(uri: Uri, dstWav: File): DecodedStats? {
        return context.contentResolver.openInputStream(uri)?.use { rawIn ->
            val input = java.io.BufferedInputStream(rawIn, 65536)
            val riffHeader = ByteArray(12)
            if (!readExact(input, riffHeader, 12)) return@use null
            val riff = String(riffHeader, 0, 4, Charsets.US_ASCII)
            val wave = String(riffHeader, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return@use null

            var audioFormat = 1
            var srcChannels = 2
            var sampleRate = 44100
            var bitsPerSample = 16
            var foundFmt = false
            var dataSize = -1L

            val chunkHead = ByteArray(8)
            while (readExact(input, chunkHead, 8)) {
                val chunkId = String(chunkHead, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHead, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL

                when (chunkId) {
                    "fmt " -> {
                        val readLen = min(chunkSize, 40L).toInt()
                        val fmtBytes = ByteArray(readLen)
                        if (!readExact(input, fmtBytes, readLen)) return@use null
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        srcChannels = (bb.short.toInt() and 0xFFFF).coerceIn(1, 8)
                        sampleRate = bb.int.coerceAtLeast(8000)
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                        if (audioFormat == 0xFFFE && fmtBytes.size >= 26) {
                            audioFormat = ByteBuffer.wrap(fmtBytes, 24, 2)
                                .order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                        }
                        val remaining = (chunkSize - readLen) + (chunkSize and 1L)
                        if (remaining > 0L) skipExact(input, remaining)
                        foundFmt = true
                    }
                    "data" -> {
                        if (!foundFmt) return@use null
                        dataSize = chunkSize
                        break
                    }
                    else -> {
                        val toSkip = chunkSize + (chunkSize and 1L)
                        if (!skipExact(input, toSkip)) return@use null
                    }
                }
            }

            if (!foundFmt || dataSize <= 0L) return@use null
            if (audioFormat != 1 && audioFormat != 3) return@use null
            if (bitsPerSample !in setOf(8, 16, 24, 32)) return@use null

            val outChannels = srcChannels.coerceIn(1, 2)
            val bytesPerFrame = (bitsPerSample / 8).coerceAtLeast(1) * srcChannels
            var totalBytesWritten = 0L

            BufferedOutputStream(FileOutputStream(dstWav), 65536).use { out ->
                WavIo.writeWavHeader(out, sampleRate, outChannels, 16, 0L)
                if (audioFormat == 1 && bitsPerSample == 16 && srcChannels in 1..2) {
                    val buf = ByteArray(65536)
                    var rem = dataSize
                    while (rem > 0L) {
                        val r = input.read(buf, 0, min(buf.size.toLong(), rem).toInt())
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        rem -= r
                        totalBytesWritten += r
                    }
                } else {
                    val chunkFrames = 4096
                    val inBuf = ByteArray(chunkFrames * bytesPerFrame)
                    val floatBuf = FloatArray(chunkFrames * srcChannels)
                    val outBuf = ByteArray(chunkFrames * outChannels * 2)
                    var rem = dataSize
                    while (rem > 0L) {
                        val want = min(inBuf.size.toLong(), rem).toInt()
                        val aligned = (want / bytesPerFrame) * bytesPerFrame
                        if (aligned <= 0) break
                        var got = 0
                        while (got < aligned) {
                            val r = input.read(inBuf, got, aligned - got)
                            if (r <= 0) break
                            got += r
                        }
                        if (got <= 0) break
                        rem -= got
                        val frames = got / bytesPerFrame
                        WavIo.decodeRawBytesToFloat(
                            raw = inBuf,
                            byteLength = frames * bytesPerFrame,
                            audioFormat = audioFormat,
                            bitsPerSample = bitsPerSample,
                            out = floatBuf
                        )
                        val written = WavIo.encodeFloatDownmixToPcm16(
                            floatBuf = floatBuf,
                            frames = frames,
                            srcChannels = srcChannels,
                            outChannels = outChannels,
                            outBytes = outBuf
                        )
                        out.write(outBuf, 0, written)
                        totalBytesWritten += written
                    }
                }
                out.flush()
            }

            if (totalBytesWritten <= 0L) return@use null
            WavIo.patchWavHeaderSizes(dstWav, sampleRate, outChannels, 16, totalBytesWritten)
            val totalFrames = totalBytesWritten / (outChannels * 2L)
            val durationMs = (totalFrames * 1000L) / sampleRate
            DecodedStats(sampleRate, outChannels, durationMs)
        }
    }

    private fun readExact(input: java.io.InputStream, buf: ByteArray, len: Int): Boolean {
        var got = 0
        while (got < len) {
            val r = input.read(buf, got, len - got)
            if (r <= 0) return false
            got += r
        }
        return true
    }

    private fun skipExact(input: java.io.InputStream, bytes: Long): Boolean {
        var skipped = 0L
        while (skipped < bytes) {
            val s = input.skip(bytes - skipped)
            if (s > 0L) {
                skipped += s
            } else {
                if (input.read() < 0) return false
                skipped += 1L
            }
        }
        return true
    }

    /**
     * Synthesizes a rich, studio-grade 4-bar 120 BPM electronic soul & drum loop WAV
     * so users can immediately test slicing, speed/pitch processing, sequencing, and exporting.
     */
    suspend fun createDemoStudioTrack(): DecodedTrackResult = withContext(Dispatchers.IO) {
        val workingWav = File(tracksDir, "track_demo_${UUID.randomUUID()}.wav")
        val sampleRate = 44100
        val channels = 2
        val bpm = 120.0
        val beatSec = 60.0 / bpm // 0.5s
        val totalBeats = 16 // 4 bars = 8.0 seconds
        val totalFrames = (sampleRate * beatSec * totalBeats).roundToInt()
        val samples = FloatArray(totalFrames * channels)
        val rng = Random(2026)

        // Chord progression (4 bars): Fm9 -> DbMaj7 -> Bbm9 -> C7alt
        val chords = arrayOf(
            doubleArrayOf(174.61, 207.65, 261.63, 311.13, 392.00), // Fm9
            doubleArrayOf(138.59, 174.61, 207.65, 261.63, 311.13), // DbMaj7
            doubleArrayOf(116.54, 138.59, 174.61, 207.65, 261.63), // Bbm9
            doubleArrayOf(130.81, 164.81, 196.00, 233.08, 311.13)  // C7
        )
        val bassRoots = doubleArrayOf(87.31, 69.30, 58.27, 65.41)

        // 1. Electric Piano Warm Chords + Sub Bass + Melodic Arpeggio
        for (f in 0 until totalFrames) {
            val t = f.toDouble() / sampleRate
            val beatPos = t / beatSec
            val barIdx = (beatPos / 4.0).toInt().coerceIn(0, 3)
            val barTime = t - barIdx * 4.0 * beatSec
            val chord = chords[barIdx]

            // Electric piano swell & decay
            val epEnv = (1.0 - exp(-barTime * 35.0)) * exp(-barTime * 0.9)
            var epL = 0.0
            var epR = 0.0
            for (idx in chord.indices) {
                val freq = chord[idx]
                val phase = 2.0 * PI * freq * t
                val tone = sin(phase) + 0.25 * sin(phase * 2.0) * exp(-barTime * 2.5)
                val pan = 0.3 + 0.4 * (idx.toDouble() / chord.size)
                epL += tone * (1.0 - pan)
                epR += tone * pan
            }
            epL *= epEnv * 0.14
            epR *= epEnv * 0.14

            // Funky syncopated sub bass
            val eighthPos = (beatPos * 2.0) % 8.0
            val bassGate = if (eighthPos < 2.5 || (eighthPos >= 3.0 && eighthPos < 5.5) || eighthPos >= 6.0) 1.0 else 0.0
            val bassLocal = (eighthPos % 2.5) * (beatSec / 2.0)
            val bassEnv = bassGate * exp(-bassLocal * 3.2)
            val bassFreq = bassRoots[barIdx] * if (eighthPos >= 6.0) 1.5 else 1.0
            val bass = (sin(2.0 * PI * bassFreq * t) + 0.3 * sin(4.0 * PI * bassFreq * t)) * bassEnv * 0.26

            // Crisp 16th-note synth pluck arpeggio in bars 2 & 4
            var arpL = 0.0
            var arpR = 0.0
            val sixteenth = (beatPos * 4.0).toInt()
            val sixteenthLocal = t - sixteenth * (beatSec / 4.0)
            if (barIdx == 1 || barIdx == 3 || sixteenth % 2 == 0) {
                val noteFreq = chord[sixteenth % chord.size] * 2.0
                val pluckEnv = exp(-sixteenthLocal * 18.0)
                val pluck = sin(2.0 * PI * noteFreq * t + 0.6 * sin(4.0 * PI * noteFreq * t) * pluckEnv) * pluckEnv * 0.11
                val pan = if (sixteenth % 2 == 0) 0.25 else 0.75
                arpL = pluck * (1.0 - pan)
                arpR = pluck * pan
            }

            samples[f * 2] = (epL + bass + arpL).toFloat()
            samples[f * 2 + 1] = (epR + bass + arpR).toFloat()
        }

        // 2. Layer punchy 808 Kicks, Crisp Snare, and Swing Hi-Hats
        val kickBeats = doubleArrayOf(0.0, 1.5, 2.0, 4.0, 5.5, 6.0, 6.75, 8.0, 9.5, 10.0, 12.0, 13.5, 14.0, 15.25)
        for (kb in kickBeats) {
            val startFrame = (kb * beatSec * sampleRate).roundToInt()
            val len = (0.32 * sampleRate).roundToInt()
            for (i in 0 until len) {
                val idx = startFrame + i
                if (idx >= totalFrames) break
                val lt = i.toDouble() / sampleRate
                val freq = 46.0 + 130.0 * exp(-lt * 34.0)
                val phase = 2.0 * PI * (46.0 * lt + (130.0 / 34.0) * (1.0 - exp(-lt * 34.0)))
                val env = exp(-lt * 8.5)
                val kick = sin(phase) * env * 0.62
                samples[idx * 2] += kick.toFloat()
                samples[idx * 2 + 1] += kick.toFloat()
            }
        }

        // Snares on beats 1, 3, 5, 7, 9, 11, 13, 15
        for (b in 1 until totalBeats step 2) {
            val startFrame = (b * beatSec * sampleRate).roundToInt()
            val len = (0.18 * sampleRate).roundToInt()
            for (i in 0 until len) {
                val idx = startFrame + i
                if (idx >= totalFrames) break
                val lt = i.toDouble() / sampleRate
                val body = sin(2.0 * PI * (190.0 + 80.0 * exp(-lt * 40.0)) * lt) * exp(-lt * 22.0)
                val noise = (rng.nextDouble() * 2.0 - 1.0) * exp(-lt * 19.0)
                val snare = (body * 0.35 + noise * 0.32)
                samples[idx * 2] += snare.toFloat()
                samples[idx * 2 + 1] += snare.toFloat()
            }
        }

        // 8th-note hi-hats
        for (h in 0 until totalBeats * 2) {
            val startFrame = (h * (beatSec * 0.5) * sampleRate).roundToInt()
            val isOpen = h % 8 == 6
            val len = ((if (isOpen) 0.16 else 0.045) * sampleRate).roundToInt()
            val decay = if (isOpen) 16.0 else 65.0
            val pan = if (h % 2 == 0) 0.38 else 0.62
            var prev = 0.0
            for (i in 0 until len) {
                val idx = startFrame + i
                if (idx >= totalFrames) break
                val lt = i.toDouble() / sampleRate
                val raw = rng.nextDouble() * 2.0 - 1.0
                val hp = raw - prev * 0.85 // crisp high-pass sheen
                prev = raw
                val hat = hp * exp(-lt * decay) * (if (h % 2 == 0) 0.16 else 0.10)
                samples[idx * 2] += (hat * (1.0 - pan)).toFloat()
                samples[idx * 2 + 1] += (hat * pan).toFloat()
            }
        }

        // Gentle master peak polish
        val buffer = AudioDspProcessor.normalizePeak(
            PcmAudioBuffer(samples, sampleRate, channels),
            targetPeakDb = -1.0f
        )

        BufferedOutputStream(FileOutputStream(workingWav), 65536).use { out ->
            WavIo.writeWav16(out, buffer)
        }
        val peaks = WavIo.computeWaveformPeaksFromFloat(buffer.samples, channels, numBins = 600)
        DecodedTrackResult(
            title = "Neon Groove 120BPM (Demo)",
            sourceFormat = "WAV",
            workingWavPath = workingWav.absolutePath,
            sampleRate = sampleRate,
            channels = channels,
            durationMs = buffer.durationMs,
            waveformPeaks = peaks
        )
    }

    private data class DecodedStats(val sampleRate: Int, val channels: Int, val durationMs: Long)

    private fun decodeWavDirect(srcWav: File, dstWav: File): DecodedStats {
        val header = WavIo.readWavHeader(srcWav)
        // If already 16-bit PCM mono/stereo, copy directly after normalizing header cleanly
        if (header.audioFormat == 1 && header.bitsPerSample == 16 && header.channels in 1..2) {
            val dataSize = header.dataSizeBytes
            BufferedOutputStream(FileOutputStream(dstWav), 65536).use { out ->
                WavIo.writeWavHeader(out, header.sampleRate, header.channels, 16, dataSize)
                srcWav.inputStream().use { input ->
                    var skipped = 0L
                    while (skipped < header.dataOffset) {
                        val s = input.skip(header.dataOffset - skipped)
                        if (s <= 0) break
                        skipped += s
                    }
                    val buf = ByteArray(65536)
                    var rem = dataSize
                    while (rem > 0) {
                        val r = input.read(buf, 0, min(buf.size.toLong(), rem).toInt())
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        rem -= r
                    }
                }
            }
            return DecodedStats(header.sampleRate, header.channels, header.durationMs)
        }

        // If 8/24/32-bit PCM or 32-bit IEEE Float WAV, stream convert to 16-bit PCM working WAV
        if (header.audioFormat == 1 || header.audioFormat == 3) {
            val outChannels = header.channels.coerceIn(1, 2)
            var totalBytesWritten = 0L
            BufferedOutputStream(FileOutputStream(dstWav), 65536).use { out ->
                WavIo.writeWavHeader(out, header.sampleRate, outChannels, 16, 0L)
                val chunkFrames = 4096
                val inBuf = ByteArray(chunkFrames * header.bytesPerFrame)
                val floatBuf = FloatArray(chunkFrames * header.channels)
                val outBuf = ByteArray(chunkFrames * outChannels * 2)

                srcWav.inputStream().use { input ->
                    var skipped = 0L
                    while (skipped < header.dataOffset) {
                        val s = input.skip(header.dataOffset - skipped)
                        if (s <= 0) break
                        skipped += s
                    }
                    var rem = header.dataSizeBytes
                    while (rem > 0) {
                        val want = min(inBuf.size.toLong(), rem).toInt()
                        val aligned = (want / header.bytesPerFrame) * header.bytesPerFrame
                        if (aligned <= 0) break
                        var got = 0
                        while (got < aligned) {
                            val r = input.read(inBuf, got, aligned - got)
                            if (r <= 0) break
                            got += r
                        }
                        if (got <= 0) break
                        rem -= got

                        val frames = got / header.bytesPerFrame
                        WavIo.decodeRawBytesToFloat(
                            raw = inBuf,
                            byteLength = frames * header.bytesPerFrame,
                            audioFormat = header.audioFormat,
                            bitsPerSample = header.bitsPerSample,
                            out = floatBuf
                        )
                        val written = WavIo.encodeFloatDownmixToPcm16(
                            floatBuf = floatBuf,
                            frames = frames,
                            srcChannels = header.channels,
                            outChannels = outChannels,
                            outBytes = outBuf
                        )
                        out.write(outBuf, 0, written)
                        totalBytesWritten += written
                    }
                }
            }
            WavIo.patchWavHeaderSizes(dstWav, header.sampleRate, outChannels, 16, totalBytesWritten)
            val totalFrames = totalBytesWritten / (outChannels * 2)
            val durationMs = (totalFrames * 1000L) / header.sampleRate
            return DecodedStats(header.sampleRate, outChannels, durationMs)
        }

        // Compressed WAV fallback -> MediaCodec
        return decodeWithMediaCodec(
            setDataSource = { it.setDataSource(srcWav.absolutePath) },
            dstWav = dstWav
        )
    }

    /**
     * Decodes MP3, MP4/M4A (AAC), FLAC, OGG, Opus, etc. via Android MediaExtractor + MediaCodec.
     */
    private fun decodeWithMediaCodec(
        setDataSource: (MediaExtractor) -> Unit,
        dstWav: File
    ): DecodedStats {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            setDataSource(extractor)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }

            require(audioTrackIndex >= 0 && inputFormat != null) {
                "No audio track found in selected file."
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else {
                44100
            }
            var channels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else {
                2
            }
            var pcmEncoding = if (inputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                inputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var totalPcm16Bytes = 0L
            BufferedOutputStream(FileOutputStream(dstWav), 65536).use { out ->
                // Write 44-byte placeholder header; we patch exact sizes after decoding completes
                WavIo.writeWavHeader(out, sampleRate, channels.coerceIn(1, 2), 16, 0L)

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var stallCount = 0

                while (!sawOutputEos && stallCount < 500) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outIdx >= 0 -> {
                            stallCount = 0
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val written = writeDecodedChunkAsPcm16(
                                    outBuf = outBuf,
                                    sizeBytes = bufferInfo.size,
                                    srcChannels = channels,
                                    pcmEncoding = pcmEncoding,
                                    out = out
                                )
                                totalPcm16Bytes += written
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = codec.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                pcmEncoding = newFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (sawInputEos) stallCount++
                        }
                    }
                }
            }

            val finalChannels = channels.coerceIn(1, 2)
            require(totalPcm16Bytes > 0L) { "Decoded audio stream was empty." }
            WavIo.patchWavHeaderSizes(dstWav, sampleRate, finalChannels, 16, totalPcm16Bytes)
            val totalFrames = totalPcm16Bytes / (finalChannels * 2L)
            val durationMs = (totalFrames * 1000L) / sampleRate
            return DecodedStats(sampleRate, finalChannels, durationMs)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeDecodedChunkAsPcm16(
        outBuf: ByteBuffer,
        sizeBytes: Int,
        srcChannels: Int,
        pcmEncoding: Int,
        out: BufferedOutputStream
    ): Long {
        val raw = ByteArray(sizeBytes)
        outBuf.get(raw)
        val converted = convertDecodedPcmToPcm16(
            raw = raw,
            sizeBytes = sizeBytes,
            srcChannels = srcChannels,
            pcmEncoding = pcmEncoding
        )
        if (converted.isNotEmpty()) {
            out.write(converted)
        }
        return converted.size.toLong()
    }

    companion object {
        /**
         * Converts decoded PCM chunks (16-bit, 8-bit unsigned, or 32-bit float; 1..8 channels)
         * into little-endian 16-bit mono/stereo PCM bytes with ITU-style multichannel downmixing.
         */
        fun convertDecodedPcmToPcm16(
            raw: ByteArray,
            sizeBytes: Int,
            srcChannels: Int,
            pcmEncoding: Int
        ): ByteArray {
            val safeSrcChannels = srcChannels.coerceIn(1, 8)
            val safeSize = min(sizeBytes, raw.size)
            if (safeSize <= 0) return ByteArray(0)

            // Fast path: 16-bit PCM mono or stereo -> return straight through
            if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT && safeSrcChannels in 1..2) {
                return if (safeSize == raw.size) raw else raw.copyOf(safeSize)
            }

            val outChannels = safeSrcChannels.coerceIn(1, 2)
            return when (pcmEncoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val bytesPerFrame = safeSrcChannels * 4
                    val frames = safeSize / bytesPerFrame
                    if (frames <= 0) return ByteArray(0)
                    val floatBuf = FloatArray(frames * safeSrcChannels)
                    WavIo.decodeRawBytesToFloat(
                        raw = raw,
                        byteLength = frames * bytesPerFrame,
                        audioFormat = 3,
                        bitsPerSample = 32,
                        out = floatBuf
                    )
                    val outBytes = ByteArray(frames * outChannels * 2)
                    WavIo.encodeFloatDownmixToPcm16(floatBuf, frames, safeSrcChannels, outChannels, outBytes)
                    outBytes
                }
                AudioFormat.ENCODING_PCM_8BIT -> {
                    val bytesPerFrame = safeSrcChannels
                    val frames = safeSize / bytesPerFrame
                    if (frames <= 0) return ByteArray(0)
                    val floatBuf = FloatArray(frames * safeSrcChannels)
                    WavIo.decodeRawBytesToFloat(
                        raw = raw,
                        byteLength = frames * bytesPerFrame,
                        audioFormat = 1,
                        bitsPerSample = 8,
                        out = floatBuf
                    )
                    val outBytes = ByteArray(frames * outChannels * 2)
                    WavIo.encodeFloatDownmixToPcm16(floatBuf, frames, safeSrcChannels, outChannels, outBytes)
                    outBytes
                }
                else -> {
                    // Multi-channel (>2ch) 16-bit PCM downmix to stereo
                    val bytesPerFrame = safeSrcChannels * 2
                    val frames = safeSize / bytesPerFrame
                    if (frames <= 0) return ByteArray(0)
                    val floatBuf = FloatArray(frames * safeSrcChannels)
                    WavIo.decodeRawBytesToFloat(
                        raw = raw,
                        byteLength = frames * bytesPerFrame,
                        audioFormat = 1,
                        bitsPerSample = 16,
                        out = floatBuf
                    )
                    val outBytes = ByteArray(frames * outChannels * 2)
                    WavIo.encodeFloatDownmixToPcm16(floatBuf, frames, safeSrcChannels, outChannels, outBytes)
                    outBytes
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun inferFormatLabel(ext: String, mime: String): String {
        return when {
            ext == "FLAC" || mime.contains("flac", ignoreCase = true) -> "FLAC"
            ext == "WAV" || mime.contains("wav", ignoreCase = true) -> "WAV"
            ext == "MP3" || mime.contains("mpeg", ignoreCase = true) -> "MP3"
            ext == "MP4" || ext == "M4A" || mime.contains("mp4", ignoreCase = true) -> "MP4"
            ext.isNotBlank() && ext.length <= 5 -> ext
            else -> "AUDIO"
        }
    }
}
