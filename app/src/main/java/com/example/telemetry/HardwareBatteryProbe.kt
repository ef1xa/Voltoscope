package com.example.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.example.data.BatterySessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

data class BatterySampleOutput(
    val snapshot: BatterySnapshot,
    val completedSession: BatterySessionEntity? = null
)

/**
 * Samples real hardware battery telemetry (Volts, Amps, Watts, mA, temperature, capacity,
 * charging/discharging session archiving, Screen On/Off, Deep Sleep, Awake, RAM, Network)
 * using Android system APIs and — when root is granted — /sys/class/power_supply/battery.
 */
class HardwareBatteryProbe(
    private val context: Context,
    private val rootShell: RootShellExecutor
) {
    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private var lastTrafficTimeMs: Long = 0L
    private var lastTotalRxBytes: Long = -1L
    private var lastTotalTxBytes: Long = -1L

    // Real-time Charging / Discharging Session Tracker
    private var sessionInitialized = false
    private var sessionCharging = false
    private var sessionPluggedSource = "Battery"
    private var sessionStartTimeMs = 0L
    private var sessionStartLevel = 0
    private var sessionStartChargeMah = 0.0
    private var sessionStartDeepSleepMs = 0L
    private var sessionIntegratedMah = 0.0
    private var sessionScreenOnMs = 0L
    private var sessionPeakWatts = 0.0
    private var sessionPeakAmps = 0.0
    private var sessionPowerSum = 0.0
    private var sessionCurrentSum = 0.0
    private var sessionTempSum = 0.0
    private var sessionMaxTempC = 0.0
    private var sessionSampleCount = 0
    private var lastSampleTimeMs = 0L
    private var lastSnapshot: BatterySnapshot? = null
    private var prevChargeCounterMah = 0.0
    private var prevDeepSleepMs = 0L

    // Sticky per-source unit detection (true = microamps, false/null = milliamps)
    @Volatile private var bmUnitIsMicroAmps: Boolean? = null
    @Volatile private var sysfsUnitIsMicroAmps: Boolean? = null
    @Volatile private var lastValidRootCurrentMa: Double? = null
    @Volatile private var lastValidRootCurrentAtMs: Long = 0L
    @Volatile private var lastValidRootCharging: Boolean = false
    @Volatile private var lastCalLogCharging: Boolean? = null

    // Per-state live discharge accumulators (reset when unplugging or manually resetting session)
    private var liveScreenOnMah = 0.0
    private var liveScreenOnTrackedMs = 0L
    private var liveDeepSleepMah = 0.0
    private var liveAwakeScreenOffMah = 0.0
    private var liveScreenOffTrackedMs = 0L
    private var baselineInitialized = false
    private var baselineSeededWithRootSoT = false
    private var baselineScreenOnMah = 0.0
    private var baselineDeepSleepMah = 0.0
    private var baselineAwakeScreenOffMah = 0.0

    // Monotonic since-last-unplugged trackers (never fall back to since-boot totals)
    private var unpluggedTimersInitialized = false
    private var unpluggedStartElapsedMs = 0L
    private var unpluggedStartUptimeMs = 0L
    private var unpluggedScreenOnMs = 0L
    private var unpluggedStartedByTransition = false

    // Offsets captured on partial-charge unplugs where Android did not reset dumpsys batterystats
    private var rootOffsetRealtimeMs = 0L
    private var rootOffsetUptimeMs = 0L
    private var rootOffsetScreenOnMs = 0L
    private var rootOffsetScreenOffRealtimeMs = 0L
    private var rootOffsetScreenOffUptimeMs = 0L
    private var rootOffsetScreenOnMah = 0.0
    private var rootOffsetScreenOffMah = 0.0

    fun archiveAndResetSession(): BatterySessionEntity? {
        val prev = lastSnapshot
        val archived = if (sessionInitialized && prev != null) {
            buildSessionEntity(prev, minDurationMs = 5_000L)
        } else null
        sessionInitialized = false
        sessionIntegratedMah = 0.0
        sessionScreenOnMs = 0L
        sessionPeakWatts = 0.0
        sessionPeakAmps = 0.0
        sessionPowerSum = 0.0
        sessionCurrentSum = 0.0
        sessionTempSum = 0.0
        sessionMaxTempC = 0.0
        sessionSampleCount = 0
        liveScreenOnMah = 0.0
        liveScreenOnTrackedMs = 0L
        liveDeepSleepMah = 0.0
        liveAwakeScreenOffMah = 0.0
        liveScreenOffTrackedMs = 0L
        baselineInitialized = false
        baselineSeededWithRootSoT = false
        baselineScreenOnMah = 0.0
        baselineDeepSleepMah = 0.0
        baselineAwakeScreenOffMah = 0.0
        unpluggedTimersInitialized = false
        unpluggedScreenOnMs = 0L
        return archived
    }

    private fun buildSessionEntity(endSnap: BatterySnapshot, minDurationMs: Long): BatterySessionEntity? {
        val endTime = endSnap.timestampMs
        val durationMs = (endTime - sessionStartTimeMs).coerceAtLeast(0L)
        if (durationMs < minDurationMs || sessionSampleCount == 0) return null

        val count = sessionSampleCount.coerceAtLeast(1)
        val deepSleepDelta = (endSnap.deepSleepMs - sessionStartDeepSleepMs).coerceAtLeast(0L)
            .coerceAtMost(durationMs)
        val screenOn = sessionScreenOnMs.coerceIn(0L, durationMs)
        val screenOff = (durationMs - screenOn).coerceAtLeast(0L)
        val levelDelta = endSnap.levelPercent - sessionStartLevel
        val counterDelta = if (endSnap.chargeCounterMah > 0.0 && sessionStartChargeMah > 0.0) {
            abs(endSnap.chargeCounterMah - sessionStartChargeMah)
        } else 0.0
        val mahDelta = if (counterDelta >= 1.0) counterDelta else sessionIntegratedMah

        return BatterySessionEntity(
            isCharging = sessionCharging,
            pluggedSource = sessionPluggedSource,
            startTimeMs = sessionStartTimeMs,
            endTimeMs = endTime,
            durationMs = durationMs,
            startLevel = sessionStartLevel,
            endLevel = endSnap.levelPercent,
            levelDelta = levelDelta,
            mahDelta = mahDelta,
            screenOnMs = screenOn,
            screenOffMs = screenOff,
            deepSleepMs = deepSleepDelta,
            avgPowerWatts = sessionPowerSum / count,
            peakPowerWatts = sessionPeakWatts,
            avgCurrentMa = sessionCurrentSum / count,
            peakAmps = sessionPeakAmps,
            avgTempC = sessionTempSum / count,
            maxTempC = sessionMaxTempC,
            ratePercentPerHr = endSnap.sessionRatePercentPerHr
        )
    }

    suspend fun sample(
        useRoot: Boolean,
        rootScreenOnMs: Long? = null,
        rootBatteryRealtimeMs: Long? = null,
        rootBatteryUptimeMs: Long? = null,
        rootScreenOffRealtimeMs: Long? = null,
        rootScreenOffUptimeMs: Long? = null,
        rootScreenOnDischargeMah: Double? = null,
        rootScreenOffDischargeMah: Double? = null,
        fallbackScreenOnBaselineMs: Long = 0L
    ): BatterySampleOutput = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val levelRaw = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scaleRaw = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val bmCapacity = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val levelPercent = when {
            levelRaw >= 0 && scaleRaw > 0 -> ((levelRaw * 100f) / scaleRaw).toInt().coerceIn(0, 100)
            bmCapacity in 0..100 -> bmCapacity
            else -> 0
        }

        val statusInt = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val pluggedInt = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = statusInt == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusInt == BatteryManager.BATTERY_STATUS_FULL ||
            pluggedInt > 0

        val statusLabel = when (statusInt) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not Charging"
            else -> if (pluggedInt > 0) "Plugged" else "Discharging"
        }

        val pluggedSource = when (pluggedInt) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Adapter"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB Port"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            else -> "Battery"
        }

        var voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        if (voltageMv > 100_000) voltageMv /= 1000

        val tempDeci = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        var temperatureC = tempDeci / 10.0

        val healthInt = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val healthLabel = when (healthInt) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
            else -> "Unknown"
        }
        val technology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.ifBlank { "Li-ion" } ?: "Li-ion"

        val bmCurrentNowRaw = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val bmCurrentAvgRaw = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val bmChargeCounterUah = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)

        val isFull = statusInt == BatteryManager.BATTERY_STATUS_FULL
        val isNotChargingWhilePlugged = statusInt == BatteryManager.BATTERY_STATUS_NOT_CHARGING

        bmUnitIsMicroAmps = detectMicroAmpUnit(
            currentLocked = bmUnitIsMicroAmps,
            rawNow = bmCurrentNowRaw.toLong(),
            rawAvg = bmCurrentAvgRaw.toLong(),
            levelPercent = levelPercent,
            isFull = isFull
        )

        var currentMa = normalizeCurrentToMa(
            rawValue = bmCurrentNowRaw.toLong(),
            isMicroAmps = bmUnitIsMicroAmps == true,
            isCharging = isCharging && !isNotChargingWhilePlugged,
            isFull = isFull
        )
        var averageCurrentMa = normalizeCurrentToMa(
            rawValue = bmCurrentAvgRaw.toLong(),
            isMicroAmps = bmUnitIsMicroAmps == true,
            isCharging = isCharging && !isNotChargingWhilePlugged,
            isFull = isFull
        )
        var chargeCounterMah = if (bmChargeCounterUah > 0) bmChargeCounterUah / 1000.0 else 0.0

        var cycleCount: Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else null

        var designCapacityMah: Int? = readDesignCapacityFromPowerProfile()
        var fullChargeCapacityMah: Int? = null
        var fromRootSysfs = false
        var sysfsRawCurrentForLog: Long? = null

        if (useRoot) {
            val sysfsMap = readPowerSupplySysfsBatch()
            if (sysfsMap.isNotEmpty()) {
                fromRootSysfs = true
                val rawNowSysfs = sysfsMap["current_now"]?.toLongOrNull()
                val rawAvgSysfs = sysfsMap["current_avg"]?.toLongOrNull()
                sysfsRawCurrentForLog = rawNowSysfs
                if (rawNowSysfs != null || rawAvgSysfs != null) {
                    sysfsUnitIsMicroAmps = detectMicroAmpUnit(
                        currentLocked = sysfsUnitIsMicroAmps,
                        rawNow = rawNowSysfs ?: 0L,
                        rawAvg = rawAvgSysfs ?: 0L,
                        levelPercent = levelPercent,
                        isFull = isFull
                    )
                }
                rawNowSysfs?.let { raw ->
                    currentMa = normalizeCurrentToMa(
                        rawValue = raw,
                        isMicroAmps = sysfsUnitIsMicroAmps == true,
                        isCharging = isCharging && !isNotChargingWhilePlugged,
                        isFull = isFull
                    )
                    if (abs(currentMa) > 0.5) {
                        lastValidRootCurrentMa = currentMa
                        lastValidRootCurrentAtMs = now
                        lastValidRootCharging = isCharging
                    }
                }
                rawAvgSysfs?.let { raw ->
                    averageCurrentMa = normalizeCurrentToMa(
                        rawValue = raw,
                        isMicroAmps = sysfsUnitIsMicroAmps == true,
                        isCharging = isCharging && !isNotChargingWhilePlugged,
                        isFull = isFull
                    )
                }
                sysfsMap["voltage_now"]?.toLongOrNull()?.let { raw ->
                    val mv = if (raw > 100_000L) (raw / 1000L).toInt() else raw.toInt()
                    if (mv in 2500..11_000) voltageMv = mv
                }
                sysfsMap["temp"]?.toLongOrNull()?.let { raw ->
                    val c = if (abs(raw) > 1000L) raw / 1000.0 else raw / 10.0
                    if (c in -20.0..110.0) temperatureC = c
                }
                sysfsMap["charge_counter"]?.toLongOrNull()?.let { raw ->
                    if (raw > 0L) chargeCounterMah = if (raw > 100_000L) raw / 1000.0 else raw.toDouble()
                }
                sysfsMap["charge_full_design"]?.toLongOrNull()?.let { raw ->
                    val mah = if (raw > 100_000L) (raw / 1000L).toInt() else raw.toInt()
                    if (mah in 500..25000) designCapacityMah = mah
                }
                sysfsMap["charge_full"]?.toLongOrNull()?.let { raw ->
                    val mah = if (raw > 100_000L) (raw / 1000L).toInt() else raw.toInt()
                    if (mah in 500..25000) fullChargeCapacityMah = mah
                }
                sysfsMap["cycle_count"]?.toIntOrNull()?.let { c ->
                    if (c >= 0) cycleCount = c
                }
            }
        } else if (abs(currentMa) < 0.5 &&
            lastValidRootCurrentMa != null &&
            lastValidRootCharging == isCharging &&
            (now - lastValidRootCurrentAtMs) <= 8_000L
        ) {
            // Keep smooth non-zero reading on 1s BatteryManager ticks if HAL returns 0 while root sysfs works
            currentMa = lastValidRootCurrentMa!!
        }

        if (fullChargeCapacityMah == null && chargeCounterMah > 100.0 && levelPercent >= 10) {
            fullChargeCapacityMah = ((chargeCounterMah / levelPercent) * 100.0).toInt()
                .takeIf { it in 800..25000 }
        }

        val healthPercent = if (designCapacityMah != null && fullChargeCapacityMah != null && designCapacityMah > 0) {
            ((fullChargeCapacityMah.toDouble() / designCapacityMah.toDouble()) * 100.0)
                .toInt().coerceIn(1, 105)
        } else null

        val volts = voltageMv / 1000.0
        val amps = currentMa / 1000.0
        val powerWatts = volts * amps
        val isScreenOn = powerManager.isInteractive

        if (lastCalLogCharging != isCharging && abs(currentMa) > 1.0) {
            lastCalLogCharging = isCharging
            val unitTag = if ((if (fromRootSysfs) sysfsUnitIsMicroAmps else bmUnitIsMicroAmps) == true) "µA" else "mA"
            AppLogger.telemetry(
                "Power",
                String.format(
                    java.util.Locale.US,
                    "Calibrated (%s, %s): %.0f mA · %.2f W @ %.3f V (bmRaw=%d, sysfsRaw=%s)",
                    if (isCharging) "charging" else "discharging",
                    unitTag,
                    currentMa,
                    powerWatts,
                    volts,
                    bmCurrentNowRaw,
                    sysfsRawCurrentForLog?.toString() ?: "n/a"
                )
            )
        }

        val bootUptimeMs = SystemClock.uptimeMillis()
        val bootElapsedMs = SystemClock.elapsedRealtime().coerceAtLeast(1L)

        val rawWallDtMs = if (lastSampleTimeMs > 0L) (now - lastSampleTimeMs).coerceAtLeast(0L) else 0L
        val sampleDtMs = rawWallDtMs.coerceAtMost(60_000L)

        val isUnplugTransition = sessionInitialized && sessionCharging && !isCharging
        val isPlugTransition = sessionInitialized && !sessionCharging && isCharging

        // Reset monotonic unplugged counters strictly when unplugging from charger
        if (!unpluggedTimersInitialized || isUnplugTransition) {
            unpluggedTimersInitialized = true
            unpluggedStartElapsedMs = bootElapsedMs
            unpluggedStartUptimeMs = bootUptimeMs
            unpluggedScreenOnMs = 0L
            if (isUnplugTransition) {
                unpluggedStartedByTransition = true
                // Capture current root batterystats as baseline in case this was a short partial charge
                // that did not trigger Android's automatic batterystats reset
                rootOffsetRealtimeMs = rootBatteryRealtimeMs ?: 0L
                rootOffsetUptimeMs = rootBatteryUptimeMs ?: 0L
                rootOffsetScreenOnMs = rootScreenOnMs ?: 0L
                rootOffsetScreenOffRealtimeMs = rootScreenOffRealtimeMs ?: 0L
                rootOffsetScreenOffUptimeMs = rootScreenOffUptimeMs ?: 0L
                rootOffsetScreenOnMah = rootScreenOnDischargeMah ?: 0.0
                rootOffsetScreenOffMah = rootScreenOffDischargeMah ?: 0.0
            }
        } else if (!isCharging && isScreenOn) {
            unpluggedScreenOnMs += sampleDtMs
        }

        // If Android automatically reset dumpsys batterystats (values dropped below offset), clear offsets
        if (rootBatteryRealtimeMs != null && rootBatteryRealtimeMs < rootOffsetRealtimeMs) {
            rootOffsetRealtimeMs = 0L
            rootOffsetUptimeMs = 0L
            rootOffsetScreenOnMs = 0L
            rootOffsetScreenOffRealtimeMs = 0L
            rootOffsetScreenOffUptimeMs = 0L
            rootOffsetScreenOnMah = 0.0
            rootOffsetScreenOffMah = 0.0
        }

        val totalTimeMs: Long
        val screenOnTimeMs: Long
        val screenOffTimeMs: Long
        val awakeScreenOffMs: Long
        val deepSleepMs: Long
        val awakeTimeMs: Long
        val timeStatsSource: String
        val hasRootBatteryStats = rootBatteryRealtimeMs != null && rootScreenOnMs != null

        if (hasRootBatteryStats) {
            val adjRealtime = (rootBatteryRealtimeMs!! - rootOffsetRealtimeMs).coerceAtLeast(0L)
            val adjUptime = ((rootBatteryUptimeMs ?: 0L) - rootOffsetUptimeMs).coerceIn(0L, adjRealtime)
            val adjScreenOn = (rootScreenOnMs!! - rootOffsetScreenOnMs).coerceIn(0L, adjRealtime)
            val adjScreenOffRt = if (rootScreenOffRealtimeMs != null) {
                (rootScreenOffRealtimeMs - rootOffsetScreenOffRealtimeMs).coerceIn(0L, adjRealtime)
            } else {
                (adjRealtime - adjScreenOn).coerceAtLeast(0L)
            }
            val adjAwakeOff = if (rootScreenOffUptimeMs != null) {
                (rootScreenOffUptimeMs - rootOffsetScreenOffUptimeMs).coerceIn(0L, adjScreenOffRt)
            } else {
                (adjUptime - adjScreenOn).coerceIn(0L, adjScreenOffRt)
            }

            totalTimeMs = adjRealtime
            screenOnTimeMs = adjScreenOn
            screenOffTimeMs = adjScreenOffRt
            awakeScreenOffMs = adjAwakeOff
            deepSleepMs = (screenOffTimeMs - awakeScreenOffMs).coerceAtLeast(0L)
            awakeTimeMs = (screenOnTimeMs + awakeScreenOffMs).coerceAtMost(totalTimeMs)
            timeStatsSource = "Root batterystats (unplugged)"
        } else {
            // Strictly track since unplug / monitor start — never show boot-wide elapsedRealtime or 24h UsageStats
            val sinceUnplugTotal = (bootElapsedMs - unpluggedStartElapsedMs).coerceAtLeast(0L)
            val sinceUnplugAwake = (bootUptimeMs - unpluggedStartUptimeMs).coerceIn(0L, sinceUnplugTotal)
            totalTimeMs = sinceUnplugTotal
            screenOnTimeMs = unpluggedScreenOnMs.coerceIn(0L, sinceUnplugAwake)
            screenOffTimeMs = (totalTimeMs - screenOnTimeMs).coerceAtLeast(0L)
            awakeScreenOffMs = (sinceUnplugAwake - screenOnTimeMs).coerceIn(0L, screenOffTimeMs)
            deepSleepMs = (screenOffTimeMs - awakeScreenOffMs).coerceAtLeast(0L)
            awakeTimeMs = (screenOnTimeMs + awakeScreenOffMs).coerceAtMost(totalTimeMs)
            timeStatsSource = if (unpluggedStartedByTransition) "Since Unplug" else "Live Session"
        }

        val deepSleepPercent = if (totalTimeMs > 0L) {
            ((deepSleepMs.toFloat() / totalTimeMs.toFloat()) * 100f).coerceIn(0f, 100f)
        } else 0f

        val effectiveCapacity = (fullChargeCapacityMah ?: designCapacityMah ?: 4000).toDouble()
            .coerceAtLeast(500.0)

        // Update Active Charging / Discharging Session & archive automatically on plug state change
        var completedSession: BatterySessionEntity? = null
        if (!sessionInitialized || isUnplugTransition || isPlugTransition) {
            val wasInitialized = sessionInitialized
            if (wasInitialized && lastSnapshot != null) {
                completedSession = buildSessionEntity(lastSnapshot!!, minDurationMs = 10_000L)
                val transitionLabel = if (isCharging) {
                    "Charger connected ($pluggedSource) — started new charging session at $levelPercent%"
                } else {
                    "Unplugged from charger — started new discharge session at $levelPercent%"
                }
                AppLogger.info("Session", transitionLabel)
            }
            sessionInitialized = true
            sessionCharging = isCharging
            sessionPluggedSource = pluggedSource
            sessionStartTimeMs = now
            sessionStartLevel = levelPercent
            sessionStartChargeMah = chargeCounterMah
            sessionStartDeepSleepMs = deepSleepMs
            sessionIntegratedMah = 0.0
            sessionScreenOnMs = 0L
            sessionPeakWatts = abs(powerWatts)
            sessionPeakAmps = abs(amps)
            sessionPowerSum = powerWatts
            sessionCurrentSum = currentMa
            sessionTempSum = temperatureC
            sessionMaxTempC = temperatureC
            sessionSampleCount = 1
            if (!isCharging) {
                // Fresh unplug or initial discharge session
                liveScreenOnMah = 0.0
                liveScreenOnTrackedMs = 0L
                liveDeepSleepMah = 0.0
                liveAwakeScreenOffMah = 0.0
                liveScreenOffTrackedMs = 0L
                baselineInitialized = false
                baselineSeededWithRootSoT = false
                baselineScreenOnMah = 0.0
                baselineDeepSleepMah = 0.0
                baselineAwakeScreenOffMah = 0.0
            }
            prevChargeCounterMah = chargeCounterMah
            prevDeepSleepMs = deepSleepMs
            lastSampleTimeMs = now
        } else {
            val integratedStepMah = abs(currentMa) * (sampleDtMs / 3_600_000.0)
            sessionIntegratedMah += integratedStepMah
            if (isScreenOn) sessionScreenOnMs += sampleDtMs
            if (abs(powerWatts) > sessionPeakWatts) sessionPeakWatts = abs(powerWatts)
            if (abs(amps) > sessionPeakAmps) sessionPeakAmps = abs(amps)
            if (temperatureC > sessionMaxTempC) sessionMaxTempC = temperatureC
            sessionPowerSum += powerWatts
            sessionCurrentSum += currentMa
            sessionTempSum += temperatureC
            sessionSampleCount++

            // Attribute live discharge energy into Screen On vs Screen Off (Deep Sleep + Awake)
            if (!isCharging && rawWallDtMs > 0L) {
                val hardwareDropMah = if (prevChargeCounterMah > 0.0 && chargeCounterMah > 0.0) {
                    (prevChargeCounterMah - chargeCounterMah).takeIf { it in 0.02..(effectiveCapacity * 0.25) }
                } else null
                val stepMah = hardwareDropMah ?: integratedStepMah
                val deepSleepDeltaMs = (deepSleepMs - prevDeepSleepMs).coerceIn(0L, rawWallDtMs)

                if (isScreenOn && deepSleepDeltaMs < rawWallDtMs / 2L) {
                    liveScreenOnMah += stepMah
                    liveScreenOnTrackedMs += sampleDtMs
                } else {
                    liveScreenOffTrackedMs += rawWallDtMs
                    val awakeDeltaMs = (rawWallDtMs - deepSleepDeltaMs).coerceAtLeast(0L)
                    val weightedSleep = deepSleepDeltaMs * 0.15
                    val weightedAwake = awakeDeltaMs * 0.85
                    val totalWeight = weightedSleep + weightedAwake
                    if (totalWeight > 0.0) {
                        liveDeepSleepMah += stepMah * (weightedSleep / totalWeight)
                        liveAwakeScreenOffMah += stepMah * (weightedAwake / totalWeight)
                    } else if (deepSleepDeltaMs > 0L) {
                        liveDeepSleepMah += stepMah
                    } else {
                        liveAwakeScreenOffMah += stepMah
                    }
                }
            }
            prevChargeCounterMah = chargeCounterMah
            prevDeepSleepMs = deepSleepMs
            lastSampleTimeMs = now
        }

        // Compute Screen On / Screen Off / Deep Sleep / Awake consumption since last unplugged
        val rawScreenOnUsedMah: Double
        val rawDeepSleepUsedMah: Double
        val rawAwakeScreenOffUsedMah: Double

        if (rootScreenOnDischargeMah != null && rootScreenOffDischargeMah != null) {
            // Exact hardware discharge telemetry directly from Android kernel batterystats
            val adjOnMah = (rootScreenOnDischargeMah - rootOffsetScreenOnMah).coerceAtLeast(0.0)
            val adjOffMah = (rootScreenOffDischargeMah - rootOffsetScreenOffMah).coerceAtLeast(0.0)
            val wSleep = deepSleepMs * 0.15
            val wAwake = awakeScreenOffMs * 0.85
            val wTotal = wSleep + wAwake
            rawScreenOnUsedMah = adjOnMah
            if (wTotal > 0.0) {
                rawDeepSleepUsedMah = adjOffMah * (wSleep / wTotal)
                rawAwakeScreenOffUsedMah = adjOffMah * (wAwake / wTotal)
            } else {
                rawDeepSleepUsedMah = 0.0
                rawAwakeScreenOffUsedMah = adjOffMah
            }
        } else {
            // Only seed historical proportional baseline when we have verified root unplugged timers
            // (and re-seed if root SoT arrives after launch so we never dump 80%+ into Awake at startup)
            if (hasRootBatteryStats && !unpluggedStartedByTransition && (!baselineInitialized || !baselineSeededWithRootSoT) && totalTimeMs > 0L) {
                baselineInitialized = true
                baselineSeededWithRootSoT = true
                val estimatedUsedSinceFullMah = ((100 - levelPercent).coerceAtLeast(0) / 100.0) * effectiveCapacity
                val wScreenOn = screenOnTimeMs * 1.00
                val wAwakeOff = awakeScreenOffMs * 0.22
                val wDeepSleep = deepSleepMs * 0.03
                val totalWeight = wScreenOn + wAwakeOff + wDeepSleep
                if (estimatedUsedSinceFullMah > 0.0 && totalWeight > 0.0) {
                    baselineScreenOnMah = estimatedUsedSinceFullMah * (wScreenOn / totalWeight)
                    baselineAwakeScreenOffMah = estimatedUsedSinceFullMah * (wAwakeOff / totalWeight)
                    baselineDeepSleepMah = estimatedUsedSinceFullMah * (wDeepSleep / totalWeight)
                } else {
                    baselineScreenOnMah = 0.0
                    baselineAwakeScreenOffMah = 0.0
                    baselineDeepSleepMah = 0.0
                }
            }
            rawScreenOnUsedMah = baselineScreenOnMah + liveScreenOnMah
            rawDeepSleepUsedMah = baselineDeepSleepMah + liveDeepSleepMah
            rawAwakeScreenOffUsedMah = baselineAwakeScreenOffMah + liveAwakeScreenOffMah
        }

        // Guard against any combined discharge exceeding 100% of battery capacity
        val maxCycleMah = effectiveCapacity
        val totalUsedMah = rawScreenOnUsedMah + rawDeepSleepUsedMah + rawAwakeScreenOffUsedMah
        val scaleFactor = if (totalUsedMah > maxCycleMah && totalUsedMah > 0.0) {
            maxCycleMah / totalUsedMah
        } else 1.0

        val screenOnUsedMah = rawScreenOnUsedMah * scaleFactor
        val deepSleepUsedMah = rawDeepSleepUsedMah * scaleFactor
        val awakeScreenOffUsedMah = rawAwakeScreenOffUsedMah * scaleFactor
        val screenOffUsedMah = deepSleepUsedMah + awakeScreenOffUsedMah

        val screenOnUsedPercent = (screenOnUsedMah / effectiveCapacity) * 100.0
        val deepSleepUsedPercent = (deepSleepUsedMah / effectiveCapacity) * 100.0
        val awakeScreenOffUsedPercent = (awakeScreenOffUsedMah / effectiveCapacity) * 100.0
        val screenOffUsedPercent = deepSleepUsedPercent + awakeScreenOffUsedPercent

        val activeRatePercentPerHr = when {
            liveScreenOnTrackedMs >= 30_000L && liveScreenOnMah > 0.05 ->
                ((liveScreenOnMah / effectiveCapacity) * 100.0) / (liveScreenOnTrackedMs / 3_600_000.0)
            isScreenOn && !isCharging && abs(currentMa) > 1.0 ->
                (abs(currentMa) / effectiveCapacity) * 100.0
            screenOnTimeMs >= 60_000L && screenOnUsedPercent > 0.05 ->
                screenOnUsedPercent / (screenOnTimeMs / 3_600_000.0)
            else -> 0.0
        }.coerceIn(0.0, 100.0)

        val idleRatePercentPerHr = when {
            liveScreenOffTrackedMs >= 30_000L && (liveDeepSleepMah + liveAwakeScreenOffMah) > 0.02 ->
                (((liveDeepSleepMah + liveAwakeScreenOffMah) / effectiveCapacity) * 100.0) / (liveScreenOffTrackedMs / 3_600_000.0)
            !isScreenOn && !isCharging && abs(currentMa) > 1.0 ->
                (abs(currentMa) / effectiveCapacity) * 100.0
            screenOffTimeMs >= 60_000L && screenOffUsedPercent > 0.05 ->
                screenOffUsedPercent / (screenOffTimeMs / 3_600_000.0)
            else -> 0.0
        }.coerceIn(0.0, 50.0)

        val sessionElapsedMs = (now - sessionStartTimeMs).coerceAtLeast(0L)
        val sessionLevelDelta = levelPercent - sessionStartLevel
        val counterDelta = if (chargeCounterMah > 0.0 && sessionStartChargeMah > 0.0) {
            abs(chargeCounterMah - sessionStartChargeMah)
        } else 0.0
        val sessionMahDelta = if (counterDelta >= 1.0) counterDelta else sessionIntegratedMah
        val sessionRatePercentPerHr = when {
            sessionElapsedMs >= 60_000L && abs(sessionLevelDelta) >= 1 ->
                (sessionLevelDelta.toDouble() / (sessionElapsedMs / 3_600_000.0))
            abs(currentMa) > 1.0 ->
                (currentMa / effectiveCapacity) * 100.0
            else -> 0.0
        }

        val chargeTimeRemainingMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isCharging) {
            batteryManager.computeChargeTimeRemaining().takeIf { it > 0L }
        } else null

        val effectiveDrainMa = abs(if (abs(averageCurrentMa) > 5.0) averageCurrentMa else currentMa)
        val estimatedDrainRemainingMs = if (!isCharging && effectiveDrainMa > 5.0) {
            val remainingMah = when {
                chargeCounterMah > 50.0 -> chargeCounterMah
                fullChargeCapacityMah != null -> fullChargeCapacityMah * (levelPercent / 100.0)
                designCapacityMah != null -> designCapacityMah * (levelPercent / 100.0)
                else -> 4000.0 * (levelPercent / 100.0)
            }
            ((remainingMah / effectiveDrainMa) * 3_600_000.0).toLong().coerceAtMost(7L * 24 * 3_600_000L)
        } else null

        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val ramTotalMb = memInfo.totalMem / (1024L * 1024L)
        val ramUsedMb = (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L) / (1024L * 1024L)

        val thermalStatusLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                else -> "Nominal"
            }
        } else {
            when {
                temperatureC >= 43.0 -> "Warm"
                temperatureC >= 48.0 -> "Hot"
                else -> "Nominal"
            }
        }

        val totalRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val totalTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val mobileRx = TrafficStats.getMobileRxBytes().coerceAtLeast(0L)
        val mobileTx = TrafficStats.getMobileTxBytes().coerceAtLeast(0L)
        val totalMobileBytes = mobileRx + mobileTx
        val totalWifiBytes = ((totalRx + totalTx) - totalMobileBytes).coerceAtLeast(0L)

        var rxKbps = 0.0
        var txKbps = 0.0
        if (lastTrafficTimeMs > 0L && lastTotalRxBytes >= 0L && now > lastTrafficTimeMs) {
            val dtSec = (now - lastTrafficTimeMs) / 1000.0
            if (dtSec > 0.1) {
                rxKbps = ((totalRx - lastTotalRxBytes).coerceAtLeast(0L) / 1024.0) / dtSec
                txKbps = ((totalTx - lastTotalTxBytes).coerceAtLeast(0L) / 1024.0) / dtSec
            }
        }
        lastTrafficTimeMs = now
        lastTotalRxBytes = totalRx
        lastTotalTxBytes = totalTx

        val snapshot = BatterySnapshot(
            timestampMs = now,
            levelPercent = levelPercent,
            isCharging = isCharging,
            statusLabel = statusLabel,
            pluggedSource = pluggedSource,
            currentMa = currentMa,
            averageCurrentMa = averageCurrentMa,
            voltageMv = voltageMv,
            powerWatts = powerWatts,
            temperatureC = temperatureC,
            chargeCounterMah = chargeCounterMah,
            designCapacityMah = designCapacityMah,
            fullChargeCapacityMah = fullChargeCapacityMah,
            healthPercent = healthPercent,
            cycleCount = cycleCount,
            healthLabel = healthLabel,
            technology = technology,
            chargeTimeRemainingMs = chargeTimeRemainingMs,
            estimatedDrainRemainingMs = estimatedDrainRemainingMs,
            isScreenOn = isScreenOn,
            isPowerSaveMode = powerManager.isPowerSaveMode,
            thermalStatusLabel = thermalStatusLabel,
            totalTimeMs = totalTimeMs,
            screenOnTimeMs = screenOnTimeMs,
            screenOffTimeMs = screenOffTimeMs,
            deepSleepMs = deepSleepMs,
            awakeTimeMs = awakeTimeMs,
            awakeScreenOffMs = awakeScreenOffMs,
            deepSleepPercent = deepSleepPercent,
            timeStatsSource = timeStatsSource,
            activeRatePercentPerHr = activeRatePercentPerHr,
            idleRatePercentPerHr = idleRatePercentPerHr,
            screenOnUsedPercent = screenOnUsedPercent,
            screenOnUsedMah = screenOnUsedMah,
            screenOffUsedPercent = screenOffUsedPercent,
            screenOffUsedMah = screenOffUsedMah,
            deepSleepUsedPercent = deepSleepUsedPercent,
            deepSleepUsedMah = deepSleepUsedMah,
            awakeScreenOffUsedPercent = awakeScreenOffUsedPercent,
            awakeScreenOffUsedMah = awakeScreenOffUsedMah,
            sessionElapsedMs = sessionElapsedMs,
            sessionLevelDelta = sessionLevelDelta,
            sessionMahDelta = sessionMahDelta,
            sessionRatePercentPerHr = sessionRatePercentPerHr,
            sessionPeakWatts = sessionPeakWatts,
            sessionPeakAmps = sessionPeakAmps,
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            netRxKbps = rxKbps,
            netTxKbps = txKbps,
            totalMobileBytes = totalMobileBytes,
            totalWifiBytes = totalWifiBytes,
            fromRootSysfs = fromRootSysfs
        )
        lastSnapshot = snapshot
        BatterySampleOutput(snapshot = snapshot, completedSession = completedSession)
    }

    /**
     * Detects whether a given current source reports in microamps (µA) or milliamps (mA).
     * Once any sample from that source exceeds 25,000 (physically impossible as mA on a phone),
     * the source is locked to µA so low trickle currents (e.g. 12,000 µA = 12 mA) stay scaled properly.
     * Meanwhile, mA-reporting kernels charging at 1,500–20,000 mA are NEVER wrongly divided by 1000.
     */
    private fun detectMicroAmpUnit(
        currentLocked: Boolean?,
        rawNow: Long,
        rawAvg: Long,
        levelPercent: Int,
        isFull: Boolean
    ): Boolean? {
        if (currentLocked == true) return true
        val validNow = if (rawNow == Int.MIN_VALUE.toLong() || rawNow == Int.MAX_VALUE.toLong()) 0L else abs(rawNow)
        val validAvg = if (rawAvg == Int.MIN_VALUE.toLong() || rawAvg == Int.MAX_VALUE.toLong()) 0L else abs(rawAvg)
        val peak = maxOf(validNow, validAvg)
        return when {
            peak >= 25_000L -> true
            (isFull || levelPercent >= 98) && peak >= 8_000L -> true
            else -> currentLocked
        }
    }

    private fun normalizeCurrentToMa(
        rawValue: Long,
        isMicroAmps: Boolean,
        isCharging: Boolean,
        isFull: Boolean
    ): Double {
        if (rawValue == Int.MIN_VALUE.toLong() || rawValue == Int.MAX_VALUE.toLong() || rawValue == 0L) return 0.0
        val absRaw = abs(rawValue.toDouble())
        val magnitudeMa = if (isMicroAmps || absRaw >= 25_000.0) absRaw / 1000.0 else absRaw
        return when {
            isFull && magnitudeMa < 50.0 -> 0.0
            isCharging -> magnitudeMa
            else -> -magnitudeMa
        }
    }

    private suspend fun readPowerSupplySysfsBatch(): Map<String, String> {
        val script = """
            DIR=""
            for d in /sys/class/power_supply/battery /sys/class/power_supply/BAT0 /sys/class/power_supply/main /sys/class/power_supply/bms; do
              if [ -d "${'$'}d" ]; then DIR="${'$'}d"; break; fi
            done
            if [ -n "${'$'}DIR" ]; then
              for f in current_now current_avg voltage_now voltage_ocv temp charge_counter charge_full charge_full_design cycle_count capacity status health technology charge_type input_current_limit constant_charge_current_max resistance; do
                if [ -r "${'$'}DIR/${'$'}f" ]; then
                  val=${'$'}(cat "${'$'}DIR/${'$'}f" 2>/dev/null | head -n 1)
                  echo "${'$'}f=${'$'}val"
                fi
              done
            fi
        """.trimIndent()
        val result = rootShell.execSu(script, timeoutMs = 2500L)
        if (!result.isSuccess) return emptyMap()
        return buildMap {
            result.stdout.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim()
                    val value = line.substring(idx + 1).trim()
                    if (value.isNotBlank()) put(key, value)
                }
            }
        }
    }

    private fun readDesignCapacityFromPowerProfile(): Int? = runCatching {
        val powerProfileClass = Class.forName("com.android.internal.os.PowerProfile")
        val instance = powerProfileClass.getConstructor(Context::class.java).newInstance(context)
        val method = powerProfileClass.getMethod("getBatteryCapacity")
        val capacity = (method.invoke(instance) as? Double)?.toInt()
        capacity?.takeIf { it in 500..25000 }
    }.getOrNull()
}
