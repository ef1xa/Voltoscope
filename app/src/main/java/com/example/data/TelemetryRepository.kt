package com.example.data

import android.content.Context
import com.example.telemetry.ActiveWakelockInfo
import com.example.telemetry.AlertMonitor
import com.example.telemetry.AppLogger
import com.example.telemetry.AppUsageCollector
import com.example.telemetry.AppUsageTelemetry
import com.example.telemetry.BatterySnapshot
import com.example.telemetry.ChargingControlState
import com.example.telemetry.ChargingController
import com.example.telemetry.HardwareBatteryProbe
import com.example.telemetry.KernelProbe
import com.example.telemetry.KernelSnapshot
import com.example.telemetry.RootInfo
import com.example.telemetry.RootShellExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

class TelemetryRepository(context: Context) {

    private val appContext = context.applicationContext
    private val database = TelemetryDatabase.getInstance(appContext)
    private val sampleDao = database.batterySampleDao()
    private val sessionDao = database.batterySessionDao()
    val preferences = TelemetryPreferences(appContext)

    val rootShell = RootShellExecutor()
    val chargingController = ChargingController(rootShell)
    private val batteryProbe = HardwareBatteryProbe(appContext, rootShell)
    private val kernelProbe = KernelProbe(appContext, rootShell)
    private val appUsageCollector = AppUsageCollector(appContext, rootShell)
    private var lastPruneAtMs: Long = 0L

    @Volatile
    private var lastPersistedSampleAtMs: Long = 0L

    @Volatile
    private var lastUnplugResetAtMs: Long = 0L

    private val _activeSessionFlow = MutableStateFlow<BatterySessionEntity?>(null)
    val activeSessionFlow: StateFlow<BatterySessionEntity?> = _activeSessionFlow.asStateFlow()

    fun observeSamplesSince(sinceMs: Long): Flow<List<BatterySampleEntity>> =
        sampleDao.observeSamplesSince(sinceMs)

    fun observeRecentSamples(limit: Int = 90): Flow<List<BatterySampleEntity>> =
        sampleDao.observeRecentSamplesDesc(limit).map { it.reversed() }

    fun observeTotalSampleCount(): Flow<Int> = sampleDao.observeSampleCount()

    fun observeSessionHistory(limit: Int = 60): Flow<List<BatterySessionEntity>> =
        sessionDao.observeRecentSessions(limit)

    suspend fun getSamplesInRange(startMs: Long, endMs: Long): List<BatterySampleEntity> =
        sampleDao.getSamplesInRange(startMs, endMs)

    suspend fun probeRoot(): RootInfo = rootShell.probeRootAccess()

    fun hasUsageAccess(): Boolean = appUsageCollector.hasUsageStatsPermission()

    suspend fun archiveAndResetChargeSession(): Boolean {
        val archived = batteryProbe.archiveAndResetSession()
        _activeSessionFlow.value = null
        if (archived != null) {
            sessionDao.insertSession(archived)
            return true
        }
        return false
    }

    /**
     * Synchronously commits the in-progress session checkpoint to flash storage.
     * Safe to invoke directly inside shutdown/destroy callbacks.
     */
    fun flushActiveSessionCheckpointSync(): Boolean {
        val cp = batteryProbe.flushActiveSessionCheckpoint(synchronous = true)
        return cp != null
    }

    /**
     * Persists both the active session checkpoint (sync commit) and a final live sample
     * to Room right before the phone restarts or powers off.
     */
    suspend fun flushSessionAndSampleForShutdown(reason: String) {
        val cp = batteryProbe.flushActiveSessionCheckpoint(synchronous = true)
        val snap = batteryProbe.getLastSnapshot()
        if (snap != null && (snap.timestampMs - lastPersistedSampleAtMs) >= 1_000L) {
            lastPersistedSampleAtMs = snap.timestampMs
            runCatching {
                sampleDao.insertSample(
                    BatterySampleEntity(
                        timestampMs = snap.timestampMs,
                        currentMa = snap.currentMa,
                        powerWatts = snap.powerWatts,
                        voltageMv = snap.voltageMv,
                        temperatureC = snap.temperatureC,
                        levelPercent = snap.levelPercent,
                        isCharging = snap.isCharging,
                        isScreenOn = snap.isScreenOn,
                        deepSleepPercent = snap.deepSleepPercent,
                        avgCpuMhz = 0,
                        activeWakelockCount = 0
                    )
                )
            }
        }
        if (cp != null) {
            val kind = if (cp.isCharging) "Charging" else "Discharging"
            AppLogger.info(
                "Session",
                "Saved active $kind session before $reason (${cp.startLevel}% -> ${cp.lastLevel}%)"
            )
        }
    }

    suspend fun deleteSession(id: Long) {
        sessionDao.deleteSession(id)
    }

    suspend fun clearSessionHistory() {
        sessionDao.clearAllSessions()
    }

    suspend fun captureAndPersistSample(
        useRoot: Boolean,
        settings: TelemetrySettings = TelemetrySettings(),
        kernelSnapshot: KernelSnapshot = KernelSnapshot(),
        fallbackScreenOnBaselineMs: Long = 0L,
        persistSample: Boolean = true
    ): BatterySnapshot {
        val activeTargets = buildList {
            add(100)
            if (settings.rootChargeLimitEnabled) add(settings.rootChargeLimitPercent)
            if (settings.chargeTargetEnabled) add(settings.chargeTargetPercent)
        }
        val chargeStopTargetPercent = activeTargets.min().coerceIn(50, 100)

        val result = batteryProbe.sample(
            useRoot = useRoot,
            rootScreenOnMs = kernelSnapshot.rootScreenOnMs,
            rootBatteryRealtimeMs = kernelSnapshot.rootBatteryRealtimeMs,
            rootBatteryUptimeMs = kernelSnapshot.rootBatteryUptimeMs,
            rootScreenOffRealtimeMs = kernelSnapshot.rootScreenOffRealtimeMs,
            rootScreenOffUptimeMs = kernelSnapshot.rootScreenOffUptimeMs,
            rootScreenOnDischargeMah = kernelSnapshot.rootScreenOnDischargeMah,
            rootScreenOffDischargeMah = kernelSnapshot.rootScreenOffDischargeMah,
            fallbackScreenOnBaselineMs = fallbackScreenOnBaselineMs,
            chargeStopTargetPercent = chargeStopTargetPercent
        )
        val snapshot = result.snapshot
        _activeSessionFlow.value = result.activeSession
        if (result.completedSession != null) {
            sessionDao.insertSession(result.completedSession)
            val completed = result.completedSession
            val kind = if (completed.isCharging) "Charging" else "Discharging"
            AppLogger.info(
                "Session",
                "Auto-saved $kind session (${completed.startLevel}% -> ${completed.endLevel}%, ${completed.durationMs / 60_000L}m)"
            )
            // When transitioning from Charging -> Discharging (unplugged), reset App Battery Usage window
            if (completed.isCharging && !snapshot.isCharging) {
                onChargerUnplugged(snapshot.timestampMs, useRoot)
            }
        }

        val minPersistGapMs = (settings.samplingIntervalMs - 250L).coerceAtLeast(750L)
        if (persistSample && (snapshot.timestampMs - lastPersistedSampleAtMs) >= minPersistGapMs) {
            lastPersistedSampleAtMs = snapshot.timestampMs
            val entity = BatterySampleEntity(
                timestampMs = snapshot.timestampMs,
                currentMa = snapshot.currentMa,
                powerWatts = snapshot.powerWatts,
                voltageMv = snapshot.voltageMv,
                temperatureC = snapshot.temperatureC,
                levelPercent = snapshot.levelPercent,
                isCharging = snapshot.isCharging,
                isScreenOn = snapshot.isScreenOn,
                deepSleepPercent = snapshot.deepSleepPercent,
                avgCpuMhz = kernelSnapshot.avgCpuMhz,
                activeWakelockCount = kernelSnapshot.activeWakelockCount
            )
            sampleDao.insertSample(entity)
            if (snapshot.timestampMs - lastPruneAtMs >= 5L * 60L * 1000L) {
                lastPruneAtMs = snapshot.timestampMs
                val cutoff = snapshot.timestampMs - 7L * 24L * 60L * 60L * 1000L
                sampleDao.pruneOlderThan(cutoff)
            }
        }

        // Evaluate root charging limit / thermal pause / bypass control
        runCatching {
            chargingController.evaluateAutoControl(snapshot, settings, useRoot)
        }

        // Evaluate thermal, high-drain, and charge-target alerts
        AlertMonitor.evaluate(appContext, snapshot, settings)
        return snapshot
    }

    suspend fun sampleKernel(useRoot: Boolean): KernelSnapshot = kernelProbe.sampleKernel(useRoot)

    suspend fun sampleUnpluggedTimeStats(useRoot: Boolean): KernelSnapshot {
        if (!useRoot) return KernelSnapshot()
        val times = kernelProbe.readBatteryTimeStatsOnly() ?: return KernelSnapshot()
        return KernelSnapshot(
            rootScreenOnMs = times.screenOnMs,
            rootBatteryRealtimeMs = times.batteryRealtimeMs,
            rootBatteryUptimeMs = times.batteryUptimeMs,
            rootScreenOffRealtimeMs = times.screenOffRealtimeMs,
            rootScreenOffUptimeMs = times.screenOffUptimeMs,
            rootScreenOnDischargeMah = times.screenOnDischargeMah,
            rootScreenOffDischargeMah = times.screenOffDischargeMah,
            capturedAtMs = System.currentTimeMillis(),
            rootUsed = true
        )
    }

    suspend fun resetBatteryStatsRoot(): Boolean {
        val ok = kernelProbe.resetBatteryStatsRoot()
        if (ok) AppLogger.root("BatteryStats", "dumpsys batterystats --reset succeeded")
        else AppLogger.warn("BatteryStats", "dumpsys batterystats --reset failed")
        return ok
    }

    suspend fun whitelistBatteryOptimizationRoot(): Boolean {
        val pkg = appContext.packageName
        val res = rootShell.execSu("dumpsys deviceidle whitelist +$pkg")
        if (res.isSuccess) AppLogger.root("Doze", "Whitelisted $pkg in deviceidle")
        else AppLogger.warn("Doze", "Root whitelist failed (code=${res.exitCode}): ${res.stderr.trim()}")
        return res.isSuccess
    }

    suspend fun grantUsageAccessViaRoot(): Boolean {
        val pkg = appContext.packageName
        val uid = android.os.Process.myUid()
        val script = """
            appops set $pkg android:get_usage_stats allow 2>/dev/null || appops set $pkg GET_USAGE_STATS allow 2>/dev/null || cmd appops set --uid $uid GET_USAGE_STATS allow 2>/dev/null || true
            appops set $pkg android:access_restricted_settings allow 2>/dev/null || appops set $pkg ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null || true
            pm grant $pkg android.permission.PACKAGE_USAGE_STATS 2>/dev/null || true
            true
        """.trimIndent()
        val res = rootShell.execSu(script, timeoutMs = 4000L)
        val granted = hasUsageAccess()
        if (granted) {
            AppLogger.root("UsageAccess", "Granted GET_USAGE_STATS & unlocked Restricted Settings via root")
        } else {
            AppLogger.warn("UsageAccess", "Root appops completed (code=${res.exitCode}) but Usage Access still denied")
        }
        return granted
    }

    suspend fun onChargerUnplugged(timestampMs: Long, useRoot: Boolean) {
        if (timestampMs - lastUnplugResetAtMs < 10_000L) return
        lastUnplugResetAtMs = timestampMs
        preferences.setLastUnpluggedAtMs(timestampMs)
        appUsageCollector.markUnplugged(timestampMs, useRoot)
        AppLogger.info("AppUsage", "Phone unplugged — reset app battery usage counters")
    }

    suspend fun collectAppUsage(
        sinceMs: Long,
        useRoot: Boolean,
        avgCurrentMa: Double,
        batteryCapacityMah: Double,
        activeWakelocks: List<ActiveWakelockInfo>
    ): List<AppUsageTelemetry> = appUsageCollector.collectAppTelemetry(
        sinceMs = sinceMs,
        useRoot = useRoot,
        avgDeviceCurrentMa = avgCurrentMa,
        batteryCapacityMah = batteryCapacityMah,
        activeWakelocks = activeWakelocks
    )

    suspend fun probeChargingSwitch(): ChargingControlState =
        chargingController.probeSwitchNode()

    suspend fun setChargingPausedRoot(paused: Boolean, reason: String): Boolean =
        chargingController.setChargingPaused(paused, reason)

    suspend fun forceStopAppViaRoot(packageName: String): Boolean {
        if (!PACKAGE_NAME_REGEX.matches(packageName) || packageName == appContext.packageName) return false
        val res = rootShell.execSu("am force-stop $packageName", timeoutMs = 3000L)
        if (res.isSuccess) AppLogger.root("AwakeBlame", "Force-stopped $packageName via root")
        else AppLogger.warn("AwakeBlame", "Force-stop failed for $packageName (code=${res.exitCode})")
        return res.isSuccess
    }

    suspend fun restrictAppBackgroundViaRoot(packageName: String): Boolean {
        if (!PACKAGE_NAME_REGEX.matches(packageName) || packageName == appContext.packageName) return false
        val script = """
            appops set $packageName RUN_ANY_IN_BACKGROUND ignore 2>/dev/null || true
            appops set $packageName RUN_IN_BACKGROUND ignore 2>/dev/null || true
            am set-standby-bucket $packageName restricted 2>/dev/null || true
            true
        """.trimIndent()
        val res = rootShell.execSu(script, timeoutMs = 3500L)
        if (res.isSuccess) AppLogger.root("AwakeBlame", "Restricted background activity & standby bucket for $packageName")
        else AppLogger.warn("AwakeBlame", "Background restrict failed for $packageName (code=${res.exitCode})")
        return res.isSuccess
    }

    suspend fun clearHistory() {
        sampleDao.clearAll()
    }

    companion object {
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

        @Volatile
        private var instance: TelemetryRepository? = null

        fun getInstance(context: Context): TelemetryRepository =
            instance ?: synchronized(this) {
                instance ?: TelemetryRepository(context.applicationContext).also { instance = it }
            }
    }
}
