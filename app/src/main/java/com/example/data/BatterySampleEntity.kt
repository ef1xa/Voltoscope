package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "battery_samples",
    indices = [Index(value = ["timestampMs"])]
)
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val currentMa: Double,
    val powerWatts: Double,
    val voltageMv: Int,
    val temperatureC: Double,
    val levelPercent: Int,
    val isCharging: Boolean,
    val isScreenOn: Boolean,
    val deepSleepPercent: Float,
    val avgCpuMhz: Int,
    val activeWakelockCount: Int
)
