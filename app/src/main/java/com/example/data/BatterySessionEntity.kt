package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "battery_sessions",
    indices = [Index(value = ["endTimeMs"])]
)
data class BatterySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val isCharging: Boolean,
    val pluggedSource: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMs: Long,
    val startLevel: Int,
    val endLevel: Int,
    val levelDelta: Int,
    val mahDelta: Double,
    val screenOnMs: Long,
    val screenOffMs: Long,
    val deepSleepMs: Long,
    val avgPowerWatts: Double,
    val peakPowerWatts: Double,
    val avgCurrentMa: Double,
    val peakAmps: Double,
    val avgTempC: Double,
    val maxTempC: Double,
    val ratePercentPerHr: Double
)
