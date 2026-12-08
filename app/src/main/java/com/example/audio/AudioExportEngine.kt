package com.example.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

enum class ExportFormat(
    val label: String,
    val badge: String,
    val subtitle: String,
    val extension: String,
    val mimeType: String
) {
    WAV_24BIT(
        label = "WAV 24-bit Master",
        badge = "24-BIT PCM",
        subtitle = "Uncompressed studio master quality",
        extension = "wav",
        mimeType = "audio/wav"
    ),
    WAV_16BIT(
        label = "WAV 16-bit Lossless",
        badge = "16-BIT PCM",
        subtitle = "Universal CD-standard lossless WAV",
        extension = "wav",
        mimeType = "audio/wav"
    ),
    FLAC_16BIT(
        label = "FLAC Lossless",
        badge = "FLAC",
        subtitle = "Bit-exact compressed lossless audio",
        extension = "flac",
        mimeType = "audio/flac"
    ),
    M4A_AAC_320(
        label = "M4A High-Bitrate",
        badge = "320 KBPS",
        subtitle = "Studio 320 kbps AAC in MP4 container",
        extension = "m4a",
        mimeType = "audio/mp4"
    )
}

data class ExportConfig(
    val fileName: String,
    val format: ExportFormat = ExportFormat.WAV_24BIT,
    val targetSampleRate: Int = 48000,
    val normalizePeak: Boolean = true
)

data class ExportResult(
    val file: File,
    val format: ExportFormat,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val savedMediaStoreUri: Uri? = null
)

class AudioExportEngine(private val context: Context) {

    val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    /**
     * Renders and encodes a PcmAudioBuffer to high-quality WAV (16/24-bit), FLAC, or 320kbps M4A.
     * Supports live stage reporting, coroutine cancellation, and automatic partial-file cleanup.
     */
    suspend fun exportBuffer(
        rawBuffer: PcmAudioBuffer,
        config: ExportConfig,
        onStageChange: (String) -> Unit = {}
    ): ExportResult = withContext(Dispatchers.IO) {
        require(rawBuffer.frameCount > 0) { "Nothing to export: audio buffer is empty." }
        coroutineContext.ensureActive()

        onStageChange("Preparing stereo master…")
        var prepared = AudioDspProcessor.ensureChannels(rawBuffer, 2)
        if (prepared.sampleRate != config.targetSampleRate) {
            coroutineContext.ensureActive()
            onStageChange("Resampling to ${config.targetSampleRate / 1000.0} kHz…")
            prepared = AudioDspProcessor.resampleToRate(prepared, config.targetSampleRate)
        }
        if (config.normalizePeak) {
            coroutineContext.ensureActive()
            onStageChange("Normalizing studio peak (-0.5 dB)…")
            prepared = AudioDspProcessor.normalizePeak(prepared, targetPeakDb = -0.5f)
        }

        val safeBase = config.fileName
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .replace("..", "_")
            .trim()
            .take(64)
            .ifBlank { "ChopShopSushi_Export" }
        val uniqueName = "${safeBase}_${System.currentTimeMillis() % 100000}.${config.format.extension}"
        val dirCanonical = exportsDir.canonicalFile
        val outFile = File(dirCanonical, uniqueName).canonicalFile
        require(outFile.parentFile == dirCanonical) { "Invalid export filename." }

        try {
            coroutineContext.ensureActive()
            onStageChange("Encoding ${config.format.badge}…")
            when (config.format) {
                ExportFormat.WAV_24BIT -> {
                    BufferedOutputStream(FileOutputStream(outFile), 65536).use { out ->
                        WavIo.writeWav24(out, prepared)
                    }
                }
                ExportFormat.WAV_16BIT -> {
                    BufferedOutputStream(FileOutputStream(outFile), 65536).use { out ->
                        WavIo.writeWav16(out, prepared)
                    }
                }
                ExportFormat.FLAC_16BIT -> {
                    BufferedOutputStream(FileOutputStream(outFile), 65536).use { out ->
                        FlacEncoder.encodeToFlac(
                            output = out,
                            buffer = prepared,
                            checkCancelled = { coroutineContext.ensureActive() }
                        )
                    }
                }
                ExportFormat.M4A_AAC_320 -> {
                    encodeAacM4a(
                        outFile = outFile,
                        buffer = prepared,
                        bitrateBps = 320_000,
                        checkCancelled = { coroutineContext.ensureActive() }
                    )
                }
            }

            coroutineContext.ensureActive()
            ExportResult(
                file = outFile,
                format = config.format,
                sizeBytes = outFile.length(),
                durationMs = prepared.durationMs,
                sampleRate = prepared.sampleRate
            )
        } catch (t: Throwable) {
            runCatching { if (outFile.exists()) outFile.delete() }
            throw t
        }
    }

    /**
     * Copies an exported audio file to a user-chosen Storage Access Framework (SAF) URI.
     */
    suspend fun copyToUri(sourceFile: File, targetUri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(targetUri)?.use { out ->
            FileInputStream(sourceFile).use { input ->
                input.copyTo(out, bufferSize = 65536)
            }
            out.flush()
        } ?: throw IllegalStateException("Unable to open destination file.")
    }

    /**
     * Saves an exported audio file directly to the public Music/ChopLab directory via MediaStore
     * (API 29+ requires zero storage permissions).
     */
    suspend fun saveToMusicLibrary(sourceFile: File, displayName: String, format: ExportFormat): Uri? =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext null
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$displayName.${format.extension}")
                put(MediaStore.Audio.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Chop Shop Sushi")
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 65536)
                    }
                    out.flush()
                }
                val finishValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, finishValues, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }

    /**
     * Encodes PCM audio to 320 kbps AAC-LC inside a standard .m4a (MP4) container via MediaCodec + MediaMuxer.
     * Streams float samples directly into encoder input buffers in small chunks (no full-file ByteArray copy)
     * and enforces a stall-count timeout + cancellation check.
     */
    private fun encodeAacM4a(
        outFile: File,
        buffer: PcmAudioBuffer,
        bitrateBps: Int,
        checkCancelled: () -> Unit = {}
    ) {
        val sampleRate = buffer.sampleRate
        val channels = buffer.channels
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val samples = buffer.samples
            var sampleOffset = 0
            var inputDone = false
            var outputDone = false
            var stallCount = 0
            val bytesPerFrame = channels * 2
            var totalFramesFed = 0L
            var chunkBuf = ByteArray(16384)

            while (!outputDone && stallCount < 600) {
                checkCancelled()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (sampleOffset >= samples.size) {
                            val ptsUs = (totalFramesFed * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val maxSamplesForBuf = (inBuf.capacity() / bytesPerFrame) * channels
                            val remainingAligned = ((samples.size - sampleOffset) / channels) * channels
                            val samplesToFeed = min(maxSamplesForBuf, remainingAligned)
                            val byteLen = samplesToFeed * 2
                            if (chunkBuf.size < byteLen) {
                                chunkBuf = ByteArray(byteLen)
                            }
                            var p = 0
                            for (i in 0 until samplesToFeed) {
                                val v = (samples[sampleOffset + i].coerceIn(-1f, 1f) * 32767f)
                                    .roundToInt().coerceIn(-32768, 32767)
                                chunkBuf[p++] = (v and 0xFF).toByte()
                                chunkBuf[p++] = ((v shr 8) and 0xFF).toByte()
                            }
                            inBuf.put(chunkBuf, 0, byteLen)
                            val ptsUs = (totalFramesFed * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inIdx, 0, byteLen, ptsUs, 0)
                            sampleOffset += samplesToFeed
                            totalFramesFed += samplesToFeed / channels
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        stallCount = 0
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        stallCount = 0
                        val encoded = codec.getOutputBuffer(outIdx)
                        if (encoded != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            encoded.position(bufferInfo.offset)
                            encoded.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, encoded, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) stallCount++
                    }
                }
            }
            check(muxerStarted) { "AAC encoder did not produce an audio track." }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { if (muxerStarted) muxer.stop() }
            runCatching { muxer.release() }
        }
    }
}
