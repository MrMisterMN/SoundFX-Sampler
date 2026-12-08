package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.audio.SpeedMode
import kotlin.math.roundToLong

@Entity(tableName = "audio_tracks")
data class AudioTrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val sourceFormat: String,
    val workingWavPath: String,
    val sampleRate: Int,
    val channels: Int,
    val durationMs: Long,
    val waveformPeaksCsv: String,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun waveformPeaks(): List<Float> = parsePeaksCsv(waveformPeaksCsv)
}

@Entity(tableName = "sample_clips")
data class SampleClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: Long,
    val name: String,
    val clipWavPath: String,
    val startMs: Long,
    val endMs: Long,
    val originalDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = originalDurationMs,
    val speed: Float = 1.0f,
    val speedMode: String = SpeedMode.TAPE_VARISPEED.storageKey,
    val pitchSemitones: Float = 0f,
    val reverbMix: Float = 0f,
    val reverbRoomSize: Float = 0.55f,
    val reverse: Boolean = false,
    val gain: Float = 1.0f,
    val fadeInMs: Int = 5,
    val fadeOutMs: Int = 10,
    val accentColorIndex: Int = 0,
    val waveformPeaksCsv: String,
    val createdAt: Long = System.currentTimeMillis()
) {
    val safeTrimStartMs: Long
        get() = trimStartMs.coerceIn(0L, (originalDurationMs - 20L).coerceAtLeast(0L))

    val safeTrimEndMs: Long
        get() {
            val rawEnd = if (trimEndMs <= 0L) originalDurationMs else trimEndMs
            return rawEnd.coerceIn((safeTrimStartMs + 20L).coerceAtMost(originalDurationMs), originalDurationMs)
        }

    val trimmedDurationMs: Long
        get() = (safeTrimEndMs - safeTrimStartMs).coerceAtLeast(20L)

    val effectiveDurationMs: Long
        get() = (trimmedDurationMs / speed.coerceIn(0.25f, 3.0f)).roundToLong().coerceAtLeast(10L)

    val resolvedSpeedMode: SpeedMode
        get() = SpeedMode.fromKey(speedMode)

    fun waveformPeaks(): List<Float> = parsePeaksCsv(waveformPeaksCsv)

    fun trimmedWaveformPeaks(): List<Float> {
        val all = waveformPeaks()
        if (all.size <= 4 || originalDurationMs <= 0L) return all
        val startFrac = (safeTrimStartMs.toFloat() / originalDurationMs.toFloat()).coerceIn(0f, 0.98f)
        val endFrac = (safeTrimEndMs.toFloat() / originalDurationMs.toFloat()).coerceIn(startFrac + 0.02f, 1f)
        val fromIdx = (startFrac * (all.size - 1)).toInt().coerceIn(0, all.lastIndex)
        val toIdx = (endFrac * (all.size - 1)).toInt().coerceIn(fromIdx + 1, all.size)
        return all.subList(fromIdx, toIdx).ifEmpty { all }
    }
}

@Entity(tableName = "sequence_steps")
data class SequenceStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sequenceName: String = "Main Sequence",
    val sampleId: Long,
    val orderIndex: Int,
    val speedOverride: Float? = null,
    val repeatCount: Int = 1,
    val gapMs: Int = 0
)

@Entity(tableName = "export_records")
data class ExportRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fileName: String,
    val filePath: String,
    val formatBadge: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "drum_pad_slots")
data class DrumPadSlotEntity(
    @PrimaryKey val padIndex: Int, // 0..8 for 3x3 drum pad grid
    val sampleId: Long? = null,
    val volume: Float = 1.0f,
    val chokeGroup: Int = 0, // 0 = Off, 1 = Group A, 2 = Group B
    val muted: Boolean = false
)

fun encodePeaksCsv(peaks: List<Float>): String =
    peaks.joinToString(",") { "%.3f".format(java.util.Locale.US, it.coerceIn(0f, 1f)) }

fun parsePeaksCsv(csv: String): List<Float> {
    if (csv.isBlank()) return List(64) { 0.1f }
    return csv.split(",").mapNotNull { it.toFloatOrNull()?.coerceIn(0.03f, 1f) }
        .ifEmpty { List(64) { 0.1f } }
}
