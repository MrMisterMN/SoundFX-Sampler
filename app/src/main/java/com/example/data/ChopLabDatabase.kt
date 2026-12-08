package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AudioTrackEntity::class,
        SampleClipEntity::class,
        SequenceStepEntity::class,
        ExportRecordEntity::class,
        DrumPadSlotEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class ChopLabDatabase : RoomDatabase() {
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile
        private var INSTANCE: ChopLabDatabase? = null

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sample_clips ADD COLUMN trimStartMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sample_clips ADD COLUMN trimEndMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE sample_clips SET trimEndMs = originalDurationMs WHERE trimEndMs = 0")
                db.execSQL("ALTER TABLE sample_clips ADD COLUMN pitchSemitones REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sample_clips ADD COLUMN reverbMix REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sample_clips ADD COLUMN reverbRoomSize REAL NOT NULL DEFAULT 0.55")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `drum_pad_slots` (
                        `padIndex` INTEGER NOT NULL,
                        `sampleId` INTEGER,
                        `volume` REAL NOT NULL,
                        `chokeGroup` INTEGER NOT NULL,
                        `muted` INTEGER NOT NULL,
                        PRIMARY KEY(`padIndex`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): ChopLabDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ChopLabDatabase::class.java,
                    "choplab_studio.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
