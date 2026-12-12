package com.example.data

import android.content.Context
import android.provider.Settings
import kotlin.math.abs

/**
 * Durable on-disk snapshot of the currently active charging or discharging session.
 * Persisted continuously (on 1% steps, periodic ticks, and synchronously on shutdown/destroy)
 * so active sessions survive APK updates, process kills, and full phone restarts.
 */
data class ActiveSessionCheckpoint(
    val isCharging: Boolean,
    val pluggedSource: String,
    val startTimeMs: Long,
    val lastUpdateTimeMs: Long,
    val startLevel: Int,
    val lastLevel: Int,
    val startChargeMah: Double,
    val lastChargeMah: Double,
    val accumulatedDeepSleepMs: Long,
    val integratedMah: Double,
    val screenOnMs: Long,
    val peakWatts: Double,
    val peakAmps: Double,
    val powerSum: Double,
    val currentSum: Double,
    val tempSum: Double,
    val maxTempC: Double,
    val sampleCount: Int,
    val chargeCompletedAtMs: Long?,
    val bootCount: Int
) {
    /**
     * Converts this checkpoint into a [BatterySessionEntity] for archiving into Room
     * (e.g., when the device restarted into a different charging state or charged while off).
     */
    fun toArchivedSessionEntity(minDurationMs: Long = 20_000L): BatterySessionEntity? {
        if (sampleCount <= 0 || startTimeMs <= 0L) return null
        val endTime = if (isCharging && chargeCompletedAtMs != null && chargeCompletedAtMs >= startTimeMs) {
            chargeCompletedAtMs
        } else {
            lastUpdateTimeMs.coerceAtLeast(startTimeMs)
        }
        val durationMs = (endTime - startTimeMs).coerceAtLeast(0L)
        val levelDelta = lastLevel - startLevel
        if (durationMs < minDurationMs && abs(levelDelta) < 1) return null
        if (durationMs < 20_000L) return null

        val count = sampleCount.coerceAtLeast(1)
        val clampedScreenOn = screenOnMs.coerceIn(0L, durationMs)
        val screenOff = (durationMs - clampedScreenOn).coerceAtLeast(0L)
        val clampedDeepSleep = accumulatedDeepSleepMs.coerceIn(0L, screenOff)
        val counterDelta = if (lastChargeMah > 0.0 && startChargeMah > 0.0) {
            abs(lastChargeMah - startChargeMah)
        } else 0.0
        val mahDelta = if (counterDelta >= 1.0) counterDelta else integratedMah
        val computedRate = if (durationMs >= 30_000L && abs(levelDelta) >= 1) {
            levelDelta.toDouble() / (durationMs / 3_600_000.0)
        } else 0.0

        return BatterySessionEntity(
            isCharging = isCharging,
            pluggedSource = pluggedSource,
            startTimeMs = startTimeMs,
            endTimeMs = endTime,
            durationMs = durationMs,
            startLevel = startLevel,
            endLevel = lastLevel,
            levelDelta = levelDelta,
            mahDelta = mahDelta,
            screenOnMs = clampedScreenOn,
            screenOffMs = screenOff,
            deepSleepMs = clampedDeepSleep,
            avgPowerWatts = powerSum / count,
            peakPowerWatts = peakWatts,
            avgCurrentMa = currentSum / count,
            peakAmps = peakAmps,
            avgTempC = tempSum / count,
            maxTempC = maxTempC,
            ratePercentPerHr = computedRate
        )
    }
}

class ActiveSessionCheckpointStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun currentBootCount(): Int = runCatching {
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    fun save(checkpoint: ActiveSessionCheckpoint, synchronous: Boolean = false) {
        val editor = prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putBoolean(KEY_IS_CHARGING, checkpoint.isCharging)
            .putString(KEY_PLUGGED_SOURCE, checkpoint.pluggedSource)
            .putLong(KEY_START_TIME_MS, checkpoint.startTimeMs)
            .putLong(KEY_LAST_UPDATE_MS, checkpoint.lastUpdateTimeMs)
            .putInt(KEY_START_LEVEL, checkpoint.startLevel)
            .putInt(KEY_LAST_LEVEL, checkpoint.lastLevel)
            .putLong(KEY_START_CHARGE_MAH_BITS, checkpoint.startChargeMah.toBits())
            .putLong(KEY_LAST_CHARGE_MAH_BITS, checkpoint.lastChargeMah.toBits())
            .putLong(KEY_ACCUM_DEEP_SLEEP_MS, checkpoint.accumulatedDeepSleepMs)
            .putLong(KEY_INTEGRATED_MAH_BITS, checkpoint.integratedMah.toBits())
            .putLong(KEY_SCREEN_ON_MS, checkpoint.screenOnMs)
            .putLong(KEY_PEAK_WATTS_BITS, checkpoint.peakWatts.toBits())
            .putLong(KEY_PEAK_AMPS_BITS, checkpoint.peakAmps.toBits())
            .putLong(KEY_POWER_SUM_BITS, checkpoint.powerSum.toBits())
            .putLong(KEY_CURRENT_SUM_BITS, checkpoint.currentSum.toBits())
            .putLong(KEY_TEMP_SUM_BITS, checkpoint.tempSum.toBits())
            .putLong(KEY_MAX_TEMP_C_BITS, checkpoint.maxTempC.toBits())
            .putInt(KEY_SAMPLE_COUNT, checkpoint.sampleCount)
            .putLong(KEY_CHARGE_COMPLETED_AT_MS, checkpoint.chargeCompletedAtMs ?: -1L)
            .putInt(KEY_BOOT_COUNT, checkpoint.bootCount)

        if (synchronous) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    fun load(): ActiveSessionCheckpoint? {
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return null
        val startTime = prefs.getLong(KEY_START_TIME_MS, 0L)
        if (startTime <= 0L) return null
        val completedAt = prefs.getLong(KEY_CHARGE_COMPLETED_AT_MS, -1L).takeIf { it > 0L }
        return ActiveSessionCheckpoint(
            isCharging = prefs.getBoolean(KEY_IS_CHARGING, false),
            pluggedSource = prefs.getString(KEY_PLUGGED_SOURCE, "Battery") ?: "Battery",
            startTimeMs = startTime,
            lastUpdateTimeMs = prefs.getLong(KEY_LAST_UPDATE_MS, startTime),
            startLevel = prefs.getInt(KEY_START_LEVEL, 0).coerceIn(0, 100),
            lastLevel = prefs.getInt(KEY_LAST_LEVEL, 0).coerceIn(0, 100),
            startChargeMah = Double.fromBits(prefs.getLong(KEY_START_CHARGE_MAH_BITS, 0.0.toBits())),
            lastChargeMah = Double.fromBits(prefs.getLong(KEY_LAST_CHARGE_MAH_BITS, 0.0.toBits())),
            accumulatedDeepSleepMs = prefs.getLong(KEY_ACCUM_DEEP_SLEEP_MS, 0L).coerceAtLeast(0L),
            integratedMah = Double.fromBits(prefs.getLong(KEY_INTEGRATED_MAH_BITS, 0.0.toBits())),
            screenOnMs = prefs.getLong(KEY_SCREEN_ON_MS, 0L).coerceAtLeast(0L),
            peakWatts = Double.fromBits(prefs.getLong(KEY_PEAK_WATTS_BITS, 0.0.toBits())),
            peakAmps = Double.fromBits(prefs.getLong(KEY_PEAK_AMPS_BITS, 0.0.toBits())),
            powerSum = Double.fromBits(prefs.getLong(KEY_POWER_SUM_BITS, 0.0.toBits())),
            currentSum = Double.fromBits(prefs.getLong(KEY_CURRENT_SUM_BITS, 0.0.toBits())),
            tempSum = Double.fromBits(prefs.getLong(KEY_TEMP_SUM_BITS, 0.0.toBits())),
            maxTempC = Double.fromBits(prefs.getLong(KEY_MAX_TEMP_C_BITS, 0.0.toBits())),
            sampleCount = prefs.getInt(KEY_SAMPLE_COUNT, 1).coerceAtLeast(1),
            chargeCompletedAtMs = completedAt,
            bootCount = prefs.getInt(KEY_BOOT_COUNT, -1)
        )
    }

    fun clear(synchronous: Boolean = false) {
        val editor = prefs.edit().clear()
        if (synchronous) editor.commit() else editor.apply()
    }

    companion object {
        const val ACTIVE_SESSION_ID: Long = -1L
        private const val PREFS_NAME = "voltscope_active_session_checkpoint"
        private const val KEY_ACTIVE = "active"
        private const val KEY_IS_CHARGING = "is_charging"
        private const val KEY_PLUGGED_SOURCE = "plugged_source"
        private const val KEY_START_TIME_MS = "start_time_ms"
        private const val KEY_LAST_UPDATE_MS = "last_update_ms"
        private const val KEY_START_LEVEL = "start_level"
        private const val KEY_LAST_LEVEL = "last_level"
        private const val KEY_START_CHARGE_MAH_BITS = "start_charge_mah_bits"
        private const val KEY_LAST_CHARGE_MAH_BITS = "last_charge_mah_bits"
        private const val KEY_ACCUM_DEEP_SLEEP_MS = "accum_deep_sleep_ms"
        private const val KEY_INTEGRATED_MAH_BITS = "integrated_mah_bits"
        private const val KEY_SCREEN_ON_MS = "screen_on_ms"
        private const val KEY_PEAK_WATTS_BITS = "peak_watts_bits"
        private const val KEY_PEAK_AMPS_BITS = "peak_amps_bits"
        private const val KEY_POWER_SUM_BITS = "power_sum_bits"
        private const val KEY_CURRENT_SUM_BITS = "current_sum_bits"
        private const val KEY_TEMP_SUM_BITS = "temp_sum_bits"
        private const val KEY_MAX_TEMP_C_BITS = "max_temp_c_bits"
        private const val KEY_SAMPLE_COUNT = "sample_count"
        private const val KEY_CHARGE_COMPLETED_AT_MS = "charge_completed_at_ms"
        private const val KEY_BOOT_COUNT = "boot_count"
    }
}
