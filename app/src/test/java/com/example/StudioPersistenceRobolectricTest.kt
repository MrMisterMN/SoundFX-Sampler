package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioDecoderEngine
import com.example.audio.AudioExportEngine
import com.example.audio.ExportConfig
import com.example.audio.ExportFormat
import com.example.audio.SpeedMode
import com.example.data.ChopLabDatabase
import com.example.data.SampleClipEntity
import com.example.data.StudioRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioPersistenceRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: ChopLabDatabase
    private lateinit var repository: StudioRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ChopLabDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = StudioRepository(
            context = context,
            dao = db.studioDao(),
            decoder = AudioDecoderEngine(context),
            exporter = AudioExportEngine(context)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun atomicSequenceTransactionsMaintainContiguousIndices() = runBlocking {
        val dao = db.studioDao()
        val s1 = dao.insertSample(fakeSample("Kick"))
        val s2 = dao.insertSample(fakeSample("Snare"))
        val s3 = dao.insertSample(fakeSample("Hat"))

        val step1Id = dao.appendStepAtomic(s1)
        val step2Id = dao.appendStepAtomic(s2)
        val step3Id = dao.appendStepAtomic(s3)

        var steps = dao.getAllSequenceStepsOnce()
        assertEquals(listOf(0, 1, 2), steps.map { it.orderIndex })
        assertEquals(listOf(s1, s2, s3), steps.map { it.sampleId })

        // Move step 3 up to index 1
        dao.moveStepAtomic(step3Id, -1)
        steps = dao.getAllSequenceStepsOnce()
        assertEquals(listOf(0, 1, 2), steps.map { it.orderIndex })
        assertEquals(listOf(s1, s3, s2), steps.map { it.sampleId })

        // Duplicate step 1 right after index 0
        dao.duplicateStepAtomic(step1Id)
        steps = dao.getAllSequenceStepsOnce()
        assertEquals(listOf(0, 1, 2, 3), steps.map { it.orderIndex })
        assertEquals(listOf(s1, s1, s3, s2), steps.map { it.sampleId })

        // Remove step 2 and verify clean reindexing
        dao.removeStepAndReindexAtomic(step2Id)
        steps = dao.getAllSequenceStepsOnce()
        assertEquals(listOf(0, 1, 2), steps.map { it.orderIndex })
        assertEquals(listOf(s1, s1, s3), steps.map { it.sampleId })

        // Delete sample s1 atomically and ensure remaining step reindexes to 0
        dao.deleteSampleAndStepsAtomic(s1)
        steps = dao.getAllSequenceStepsOnce()
        assertEquals(listOf(0), steps.map { it.orderIndex })
        assertEquals(listOf(s3), steps.map { it.sampleId })
    }

    @Test
    fun migration1To2PreservesSamplesAndPopulatesNewColumns() {
        val dbName = "migration_test_${System.currentTimeMillis()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        try {
            // Create a v1 schema table matching ChopLab v1 and insert a legacy sample clip
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS sample_clips (
                                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    trackId INTEGER NOT NULL,
                                    name TEXT NOT NULL,
                                    clipWavPath TEXT NOT NULL,
                                    startMs INTEGER NOT NULL,
                                    endMs INTEGER NOT NULL,
                                    originalDurationMs INTEGER NOT NULL,
                                    speed REAL NOT NULL,
                                    speedMode TEXT NOT NULL,
                                    reverse INTEGER NOT NULL,
                                    gain REAL NOT NULL,
                                    fadeInMs INTEGER NOT NULL,
                                    fadeOutMs INTEGER NOT NULL,
                                    accentColorIndex INTEGER NOT NULL,
                                    waveformPeaksCsv TEXT NOT NULL,
                                    createdAt INTEGER NOT NULL
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                INSERT INTO sample_clips
                                (id, trackId, name, clipWavPath, startMs, endMs, originalDurationMs, speed, speedMode, reverse, gain, fadeInMs, fadeOutMs, accentColorIndex, waveformPeaksCsv, createdAt)
                                VALUES (1, 10, 'Legacy Chop', '/tmp/legacy.wav', 100, 1600, 1500, 1.25, 'TAPE', 0, 1.0, 5, 10, 2, '0.2,0.5', 1000)
                                """.trimIndent()
                            )
                        }

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int
                        ) = Unit
                    })
                    .build()
            )
            val writable = helper.writableDatabase
            ChopLabDatabase.MIGRATION_1_2.migrate(writable)

            writable.query("SELECT name, trimStartMs, trimEndMs, pitchSemitones, reverbMix, reverbRoomSize FROM sample_clips WHERE id = 1")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Legacy Chop", cursor.getString(0))
                    assertEquals(0L, cursor.getLong(1))
                    assertEquals(1500L, cursor.getLong(2))
                    assertEquals(0.0f, cursor.getFloat(3), 0.001f)
                    assertEquals(0.0f, cursor.getFloat(4), 0.001f)
                    assertEquals(0.55f, cursor.getFloat(5), 0.001f)
                }
            helper.close()
        } finally {
            SQLiteDatabase.deleteDatabase(dbFile)
        }
    }

    @Test
    fun repositoryStreamingCutExportAndCleanupWorkEndToEnd() = runBlocking {
        val track = repository.loadDemoBeat()
        val trackFile = File(track.workingWavPath)
        assertTrue(trackFile.exists())

        val cut = repository.cutSampleFromTrack(
            track = track,
            name = "Intro Loop",
            startMs = 0L,
            endMs = 1000L,
            speed = 1.0f,
            speedMode = SpeedMode.TAPE_VARISPEED,
            pitchSemitones = 2f,
            reverbMix = 0.2f,
            reverbRoomSize = 0.5f,
            reverse = false,
            accentColorIndex = 0
        )
        val clipFile = File(cut.clipWavPath)
        assertTrue("Streaming cut should create WAV file", clipFile.exists())
        assertTrue(cut.originalDurationMs in 950L..1050L)

        val stages = mutableListOf<String>()
        val exported = repository.exportSample(
            sample = cut,
            config = ExportConfig(
                fileName = "../unsafe_name_test",
                format = ExportFormat.FLAC_16BIT,
                targetSampleRate = 44100,
                normalizePeak = true
            ),
            onStageChange = { stages.add(it) }
        )
        assertTrue("Exported FLAC file must exist", exported.file.exists())
        assertTrue("Exported FLAC must live inside app exports directory", exported.file.parentFile?.name == "exports")
        assertTrue("Stage callbacks should report multi-stage progress", stages.size >= 3)

        // Delete sample and verify file cleanup
        repository.deleteSample(cut)
        assertFalse("Deleting sample must remove its WAV file from disk", clipFile.exists())

        // Clean up test files
        exported.file.delete()
        repository.deleteTrack(track)
        assertFalse("Deleting track must remove working WAV file from disk", trackFile.exists())
    }

    @Test
    fun migration2To3CreatesDrumPadSlotsTable() {
        val dbName = "migration_2_3_test_${System.currentTimeMillis()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        try {
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int
                        ) = Unit
                    })
                    .build()
            )
            val writable = helper.writableDatabase
            ChopLabDatabase.MIGRATION_2_3.migrate(writable)

            writable.execSQL(
                "INSERT INTO drum_pad_slots (padIndex, sampleId, volume, chokeGroup, muted) VALUES (0, 42, 0.85, 1, 0)"
            )
            writable.query("SELECT padIndex, sampleId, volume, chokeGroup, muted FROM drum_pad_slots WHERE padIndex = 0")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                    assertEquals(42L, cursor.getLong(1))
                    assertEquals(0.85f, cursor.getFloat(2), 0.001f)
                    assertEquals(1, cursor.getInt(3))
                    assertEquals(0, cursor.getInt(4))
                }
            helper.close()
        } finally {
            SQLiteDatabase.deleteDatabase(dbFile)
        }
    }

    @Test
    fun drumPadKitPersistenceAndSampleDeletionCleanupWork() = runBlocking {
        val created = repository.loadStudio808DrumKit()
        assertEquals(9, created.size)

        val dao = db.studioDao()
        val slots = dao.getAllDrumPadsOnce()
        assertEquals(9, slots.size)
        assertEquals(1, slots[0].chokeGroup) // Closed Hat
        assertEquals(1, slots[1].chokeGroup) // Open Hat

        // Update Pad 6 (Kick) volume and verify persistence
        val kickSlot = slots[6]
        repository.updateDrumPad(kickSlot.copy(volume = 1.25f, chokeGroup = 2))
        val updatedKick = dao.getAllDrumPadsOnce().first { it.padIndex == 6 }
        assertEquals(1.25f, updatedKick.volume, 0.001f)
        assertEquals(2, updatedKick.chokeGroup)

        // Delete sample assigned to Pad 6 and verify pad slot sampleId is cleared atomically
        val kickSample = created.first { it.first == 6 }.second
        repository.deleteSample(kickSample)
        val clearedKickSlot = dao.getAllDrumPadsOnce().first { it.padIndex == 6 }
        assertEquals(null, clearedKickSlot.sampleId)
        assertFalse("Deleted drum kit sample WAV must be removed from disk", File(kickSample.clipWavPath).exists())

        // Clean up remaining synthesized WAVs
        created.forEach { (_, sample) -> File(sample.clipWavPath).delete() }
    }

    private fun fakeSample(name: String): SampleClipEntity = SampleClipEntity(
        trackId = 1L,
        name = name,
        clipWavPath = "/tmp/$name.wav",
        startMs = 0L,
        endMs = 500L,
        originalDurationMs = 500L,
        waveformPeaksCsv = "0.2,0.5,0.8"
    )
}
