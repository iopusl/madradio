package com.radiostream.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [RadioStation::class, Alarm::class, PlayedTrack::class, FavoriteTrack::class],
    version = 5,
    exportSchema = false,
)
abstract class RadioDatabase : RoomDatabase() {
    abstract fun radioStationDao(): RadioStationDao
    abstract fun alarmDao(): AlarmDao
    abstract fun trackDao(): TrackDao

    companion object {
        @Volatile
        private var INSTANCE: RadioDatabase? = null

        // v1 -> v2: add the per-station strategy columns (preserves existing rows).
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE radio_stations ADD COLUMN tagline TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE radio_stations ADD COLUMN resolveUrl INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE radio_stations ADD COLUMN metadataSource TEXT NOT NULL DEFAULT 'ICY'")
                db.execSQL("ALTER TABLE radio_stations ADD COLUMN artSource TEXT NOT NULL DEFAULT 'LOOKUP'")
            }
        }

        // v2 -> v3: add the alarms table. (SQL verified against Room's generated
        // createAllTables for the Alarm entity.)
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `alarms` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`hour` INTEGER NOT NULL, " +
                        "`minute` INTEGER NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, " +
                        "`daysMask` INTEGER NOT NULL, " +
                        "`stationMediaId` TEXT NOT NULL, " +
                        "`stationName` TEXT NOT NULL, " +
                        "`label` TEXT NOT NULL, " +
                        "`rampSeconds` INTEGER NOT NULL, " +
                        "`snoozeMinutes` INTEGER NOT NULL)"
                )
            }
        }

        // v3 -> v4: add play_history + favorites tables (SQL matches Room's generated
        // createAllTables for PlayedTrack / FavoriteTrack).
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`track` TEXT NOT NULL, " +
                        "`stationId` TEXT NOT NULL, " +
                        "`timestamp` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favorites` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`track` TEXT NOT NULL)"
                )
            }
        }

        // v4 -> v5: no schema change. KEXP retired its old MP3 mount (502), so point rows
        // still using it at the live stream. Updating in place keeps the row id that
        // alarms, play counts and the custom order refer to.
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE radio_stations SET streamUrl = 'https://kexp.streamguys1.com/kexp160.aac' " +
                        "WHERE streamUrl = 'https://kexp-mp3-128.streamguys1.com/kexp128.mp3'"
                )
            }
        }

        fun getDatabase(context: Context): RadioDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    RadioDatabase::class.java,
                    "radio_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
