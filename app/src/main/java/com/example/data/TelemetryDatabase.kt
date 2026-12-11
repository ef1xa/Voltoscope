package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [BatterySampleEntity::class, BatterySessionEntity::class],
    version = 2,
    exportSchema = false
)
abstract class TelemetryDatabase : RoomDatabase() {
    abstract fun batterySampleDao(): BatterySampleDao
    abstract fun batterySessionDao(): BatterySessionDao

    companion object {
        @Volatile
        private var INSTANCE: TelemetryDatabase? = null

        fun getInstance(context: Context): TelemetryDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TelemetryDatabase::class.java,
                    "voltscope_telemetry.db"
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also {
                    INSTANCE = it
                }
            }
        }
    }
}
