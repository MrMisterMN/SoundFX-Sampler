package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StudioDao {
    // --- Audio Tracks ---
    @Query("SELECT * FROM audio_tracks ORDER BY createdAt DESC")
    fun observeAllTracks(): Flow<List<AudioTrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: AudioTrackEntity): Long

    @Query("DELETE FROM audio_tracks WHERE id = :trackId")
    suspend fun deleteTrackById(trackId: Long)

    // --- Sample Clips ---
    @Query("SELECT * FROM sample_clips ORDER BY createdAt DESC")
    fun observeAllSamples(): Flow<List<SampleClipEntity>>

    @Query("SELECT * FROM sample_clips WHERE id = :sampleId LIMIT 1")
    suspend fun getSampleById(sampleId: Long): SampleClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSample(sample: SampleClipEntity): Long

    @Update
    suspend fun updateSample(sample: SampleClipEntity)

    @Query("DELETE FROM sample_clips WHERE id = :sampleId")
    suspend fun deleteSampleById(sampleId: Long)

    // --- Sequence Steps ---
    @Query("SELECT * FROM sequence_steps ORDER BY orderIndex ASC, id ASC")
    fun observeAllSequenceSteps(): Flow<List<SequenceStepEntity>>

    @Query("SELECT * FROM sequence_steps ORDER BY orderIndex ASC, id ASC")
    suspend fun getAllSequenceStepsOnce(): List<SequenceStepEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSequenceStep(step: SequenceStepEntity): Long

    @Update
    suspend fun updateSequenceSteps(steps: List<SequenceStepEntity>)

    @Update
    suspend fun updateSequenceStep(step: SequenceStepEntity)

    @Query("DELETE FROM sequence_steps WHERE id = :stepId")
    suspend fun deleteSequenceStepById(stepId: Long)

    @Query("DELETE FROM sequence_steps WHERE sampleId = :sampleId")
    suspend fun deleteSequenceStepsForSample(sampleId: Long)

    @Query("DELETE FROM sequence_steps")
    suspend fun clearSequence()

    @Transaction
    suspend fun appendStepAtomic(sampleId: Long): Long {
        val existing = getAllSequenceStepsOnce()
        val nextIndex = (existing.maxOfOrNull { it.orderIndex } ?: -1) + 1
        return insertSequenceStep(
            SequenceStepEntity(
                sampleId = sampleId,
                orderIndex = nextIndex
            )
        )
    }

    @Transaction
    suspend fun duplicateStepAtomic(stepId: Long) {
        val current = getAllSequenceStepsOnce().toMutableList()
        val idx = current.indexOfFirst { it.id == stepId }
        if (idx < 0) return
        val source = current[idx]
        val copy = source.copy(id = 0L, orderIndex = idx + 1)
        val newId = insertSequenceStep(copy)
        current.add(idx + 1, copy.copy(id = newId))
        val reindexed = current.mapIndexed { index, item -> item.copy(orderIndex = index) }
        updateSequenceSteps(reindexed)
    }

    @Transaction
    suspend fun moveStepAtomic(stepId: Long, direction: Int) {
        val current = getAllSequenceStepsOnce().toMutableList()
        val idx = current.indexOfFirst { it.id == stepId }
        val target = idx + direction
        if (idx < 0 || target !in current.indices) return
        val item = current.removeAt(idx)
        current.add(target, item)
        val reindexed = current.mapIndexed { index, s -> s.copy(orderIndex = index) }
        updateSequenceSteps(reindexed)
    }

    @Transaction
    suspend fun removeStepAndReindexAtomic(stepId: Long) {
        deleteSequenceStepById(stepId)
        val remaining = getAllSequenceStepsOnce()
            .mapIndexed { index, s -> s.copy(orderIndex = index) }
        if (remaining.isNotEmpty()) {
            updateSequenceSteps(remaining)
        }
    }

    @Transaction
    suspend fun deleteSampleAndStepsAtomic(sampleId: Long) {
        clearSampleFromDrumPads(sampleId)
        deleteSequenceStepsForSample(sampleId)
        deleteSampleById(sampleId)
        val remaining = getAllSequenceStepsOnce()
            .mapIndexed { index, s -> s.copy(orderIndex = index) }
        if (remaining.isNotEmpty()) {
            updateSequenceSteps(remaining)
        }
    }

    // --- Drum Pad Slots ---
    @Query("SELECT * FROM drum_pad_slots ORDER BY padIndex ASC")
    fun observeAllDrumPads(): Flow<List<DrumPadSlotEntity>>

    @Query("SELECT * FROM drum_pad_slots ORDER BY padIndex ASC")
    suspend fun getAllDrumPadsOnce(): List<DrumPadSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDrumPad(slot: DrumPadSlotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDrumPads(slots: List<DrumPadSlotEntity>)

    @Query("UPDATE drum_pad_slots SET sampleId = NULL WHERE sampleId = :sampleId")
    suspend fun clearSampleFromDrumPads(sampleId: Long)

    @Query("DELETE FROM drum_pad_slots")
    suspend fun clearAllDrumPads()

    // --- Export Records ---
    @Query("SELECT * FROM export_records ORDER BY createdAt DESC LIMIT 20")
    fun observeExportRecords(): Flow<List<ExportRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExportRecord(record: ExportRecordEntity): Long

    @Query("DELETE FROM export_records WHERE id = :recordId")
    suspend fun deleteExportRecord(recordId: Long)
}
