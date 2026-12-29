package com.example.telemetry

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Collects accurate per-app foreground & background battery usage strictly since the last unplug,
 * completely without requiring a persistent background logger service:
 *  - Root `dumpsys batterystats --checkin` (`l` = since last unplugged) + `Estimated power use (mAh)`:
 *      • `0,l,bt` exact unplugged realtime window (works even if VoltScope was closed at unplug)
 *      • Exact per-UID `fg:` / `bg:` / `fgs:` / `cached:` mAh split from Android's BatteryUsageStats
 *      • `st` UID process state times (TOP, FGS, BACKGROUND — matching Android Settings)
 *      • `cpu` foreground vs background CPU split (`user + sys - fgCpu`)
 *      • `jb` JobScheduler background jobs & `sy` SyncAdapter syncs
 *      • `apk` background service runtimes & wakeup counts
 *      • `fgs`, `fg`, `wl` (partial & background-partial wakelocks), `nt` (network), `pwi` (PowerProfile mAh)
 *  - Standard (non-root) logger-free system APIs:
 *      • `UsageEvents` strictly within `[effectiveStart, now]` with pre-window open-interval handling
 *      • `UsageStatsManager.queryUsageStats(INTERVAL_BEST)` API 29+ FGS & visible-time supplement
 *      • `NetworkStatsManager.querySummary` strictly within `[effectiveStart, now]` for per-UID
 *        total + background-state (`STATE_DEFAULT`) RX/TX bytes without needing baselines
 */
class AppUsageCollector(
    private val context: Context,
    private val rootShell: RootShellExecutor
) {
    private val usageStatsManager =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val networkStatsManager =
        context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
    private val appOpsManager =
        context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val packageManager = context.packageManager

    // Baseline snapshots captured if VoltScope was running during a partial-charge unplug
    // (where Android does not automatically reset dumpsys batterystats).
    @Volatile
    private var baselineUnpluggedAtMs: Long = 0L
    private val rootBaselineByPkg = ConcurrentHashMap<String, RootUidStats>()
    private val trafficBaselineByUid = ConcurrentHashMap<Int, Pair<Long, Long>>()

    fun hasUsageStatsPermission(): Boolean {
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOpsManager.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOpsManager.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Called when the device unplugs from charger while VoltScope is active.
     * Captures current root batterystats & UID network counters as zero-baselines for partial charges.
     */
    suspend fun markUnplugged(unpluggedAtMs: Long, useRoot: Boolean) = withContext(Dispatchers.IO) {
        baselineUnpluggedAtMs = unpluggedAtMs
        rootBaselineByPkg.clear()
        trafficBaselineByUid.clear()

        if (useRoot) {
            val currentRoot = parseRootBatteryStatsCheckin().statsByPackage
            currentRoot.forEach { (pkg, stats) ->
                rootBaselineByPkg[pkg] = stats.copy(wakelockDetails = stats.wakelockDetails.toMutableList())
                val uidRx = TrafficStats.getUidRxBytes(stats.uid).let { if (it < 0L) 0L else it }
                val uidTx = TrafficStats.getUidTxBytes(stats.uid).let { if (it < 0L) 0L else it }
                trafficBaselineByUid[stats.uid] = uidRx to uidTx
            }
        }

        runCatching {
            activityManager.runningAppProcesses?.forEach { proc ->
                val uid = proc.uid
                if (uid > 0 && !trafficBaselineByUid.containsKey(uid)) {
                    val uidRx = TrafficStats.getUidRxBytes(uid).let { if (it < 0L) 0L else it }
                    val uidTx = TrafficStats.getUidTxBytes(uid).let { if (it < 0L) 0L else it }
                    trafficBaselineByUid[uid] = uidRx to uidTx
                }
            }
        }
    }

    suspend fun collectAppTelemetry(
        sinceMs: Long,
        useRoot: Boolean,
        avgDeviceCurrentMa: Double,
        batteryCapacityMah: Double = 4500.0,
        activeWakelocks: List<ActiveWakelockInfo> = emptyList()
    ): List<AppUsageTelemetry> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val requestedStart = sinceMs.coerceIn(0L, now)

        val runningPackages = runCatching {
            activityManager.runningAppProcesses
                ?.flatMap { it.pkgList?.toList().orEmpty() }
                ?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())

        val activeWakelocksByPkg = activeWakelocks.groupBy { it.packageName }
        val activeWakelocksByUid = activeWakelocks.groupBy { it.uid }

        val rootCheckin = if (useRoot) parseRootBatteryStatsCheckin() else RootCheckinResult(emptyMap(), null)

        // If Android reset batterystats more recently than requestedStart (e.g. unplugged while BG Monitor was off),
        // align our query window directly to Android's exact unplugged clock — zero logger needed!
        val effectiveStart = if (rootCheckin.batteryRealtimeMs != null && rootCheckin.batteryRealtimeMs > 0L) {
            val rootDerivedSince = (now - rootCheckin.batteryRealtimeMs).coerceIn(0L, now)
            if (requestedStart <= 0L || rootDerivedSince > requestedStart + 90_000L) {
                rootDerivedSince
            } else {
                requestedStart
            }
        } else {
            requestedStart
        }

        val rootParsed = applyUnplugBaselineIfApplicable(rootCheckin.statsByPackage, effectiveStart)
        val usingUnplugBaseline = rootBaselineByPkg.isNotEmpty() &&
            baselineUnpluggedAtMs > 0L &&
            abs(baselineUnpluggedAtMs - effectiveStart) <= 60_000L
        val windowMs = if (!usingUnplugBaseline && rootCheckin.batteryRealtimeMs != null && rootCheckin.batteryRealtimeMs > 0L) {
            maxOf(now - effectiveStart, rootCheckin.batteryRealtimeMs).coerceAtLeast(1_000L)
        } else {
            (now - effectiveStart).coerceAtLeast(1_000L)
        }

        val usageMap = mutableMapOf<String, UsageAccumulator>()
        val hasUsageAccess = hasUsageStatsPermission()

        // 1. Standard logger-free NetworkStatsManager query strictly for [effectiveStart, now]
        //    Provides both total RX/TX and background-state (STATE_DEFAULT) RX/TX per UID!
        val netStatsByUid = if (hasUsageAccess && now > effectiveStart) {
            queryNetworkStatsByUid(effectiveStart, now)
        } else {
            emptyMap()
        }

        // 2. Standard logger-free UsageEvents + UsageStats (API 29+ FGS/visible) strictly for [effectiveStart, now]
        if (hasUsageAccess && now > effectiveStart) {
            collectUsageEvents(effectiveStart, now, windowMs, usageMap)
            supplementFromUsageStats(effectiveStart, now, windowMs, usageMap)
        }

        // 3. Merge root dumpsys batterystats (since last unplugged)
        //    When root kernel stats are present, prefer Android's exact kernel FG & FGS durations
        //    over bucket-interpolated UsageStats to prevent pre-unplug hours bleeding in.
        for ((pkg, rootEntry) in rootParsed) {
            val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
            val rootFgWallMs = maxOf(rootEntry.fgTimeMs, rootEntry.stateTopMs).coerceAtMost(windowMs)
            if (rootFgWallMs > 0L) {
                acc.foregroundTimeMs = rootFgWallMs
            } else if (acc.foregroundTimeMs > 0L) {
                acc.foregroundTimeMs = acc.foregroundTimeMs.coerceAtMost(windowMs)
            }
            val rootFgsMs = maxOf(rootEntry.fgsTimeMs, rootEntry.stateFgsMs).coerceAtMost(windowMs)
            acc.foregroundServiceTimeMs = rootFgsMs
            if (acc.launchCount == 0 && rootEntry.fgCount > 0) {
                acc.launchCount = rootEntry.fgCount
            }
            acc.rootEntry = rootEntry
        }

        // 4. Include apps that transferred background network data even if they had no Activity or FGS
        if (netStatsByUid.isNotEmpty()) {
            for ((uid, net) in netStatsByUid) {
                if (uid < Process.FIRST_APPLICATION_UID) continue
                if (net.bgRxBytes + net.bgTxBytes < 16_384L) continue
                val pkg = runCatching { packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
                    ?: continue
                usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
            }
        }

        val effectiveBatteryMah = batteryCapacityMah.coerceAtLeast(1000.0)
        val hasTrafficBaseline = baselineUnpluggedAtMs > 0L && abs(baselineUnpluggedAtMs - effectiveStart) <= 60_000L

        val rawItems = usageMap.values.mapNotNull { acc ->
            val appInfo = resolveApplicationInfo(acc.packageName)
            val uid = appInfo?.uid ?: acc.rootEntry?.uid ?: return@mapNotNull null
            val appName = appInfo?.let {
                runCatching { packageManager.getApplicationLabel(it).toString() }.getOrNull()
            } ?: acc.packageName.substringAfterLast('.')
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            val netStats = netStatsByUid[uid]
            val rxBytes: Long
            val txBytes: Long
            if (acc.rootEntry != null && (acc.rootEntry!!.rxBytes > 0L || acc.rootEntry!!.txBytes > 0L)) {
                rxBytes = acc.rootEntry!!.rxBytes
                txBytes = acc.rootEntry!!.txBytes
            } else if (netStats != null && (netStats.rxBytes > 0L || netStats.txBytes > 0L)) {
                rxBytes = netStats.rxBytes
                txBytes = netStats.txBytes
            } else if (hasTrafficBaseline) {
                val base = trafficBaselineByUid[uid]
                val curRx = TrafficStats.getUidRxBytes(uid).let { if (it < 0L) 0L else it }
                val curTx = TrafficStats.getUidTxBytes(uid).let { if (it < 0L) 0L else it }
                if (base != null) {
                    rxBytes = (curRx - base.first).coerceAtLeast(0L)
                    txBytes = (curTx - base.second).coerceAtLeast(0L)
                } else {
                    trafficBaselineByUid[uid] = curRx to curTx
                    rxBytes = 0L
                    txBytes = 0L
                }
            } else {
                rxBytes = 0L
                txBytes = 0L
            }

            val bgNetBytes = (netStats?.bgRxBytes ?: 0L) + (netStats?.bgTxBytes ?: 0L)

            val rootEntry = acc.rootEntry
            val cpuUserMs = rootEntry?.cpuUserMs ?: 0L
            val cpuSystemMs = rootEntry?.cpuSystemMs ?: 0L
            val cpuFgMs = rootEntry?.cpuFgMs ?: 0L
            val bgCpuMs = if (rootEntry != null) {
                ((cpuUserMs + cpuSystemMs) - cpuFgMs).coerceAtLeast(0L)
            } else 0L
            val jobTimeMs = rootEntry?.jobTimeMs ?: 0L
            val jobCount = rootEntry?.jobCount ?: 0
            val syncTimeMs = rootEntry?.syncTimeMs ?: 0L
            val syncCount = rootEntry?.syncCount ?: 0

            val activeLocksForApp = activeWakelocksByPkg[acc.packageName].orEmpty() +
                activeWakelocksByUid[uid].orEmpty().filter { it.packageName != acc.packageName }

            val rootLockDetails = rootEntry?.wakelockDetails.orEmpty()
            val activeConverted = activeLocksForApp.map {
                AppWakelockDetail(name = "${it.tag} (LIVE)", durationMs = it.heldDurationMs, count = 1)
            }
            val combinedLockDetails = (activeConverted + rootLockDetails)
                .distinctBy { it.name }
                .sortedByDescending { it.durationMs }
                .take(12)

            val wakelockTimeMs = maxOf(
                rootEntry?.wakelockTimeMs ?: 0L,
                activeLocksForApp.sumOf { it.heldDurationMs }
            )
            val bgWakelockTimeMs = rootEntry?.bgWakelockTimeMs ?: 0L
            val wakelockCount = maxOf(
                rootEntry?.wakelockCount ?: 0,
                activeLocksForApp.size
            )
            val hasActiveWakelock = activeLocksForApp.isNotEmpty()

            val screenOnTimeMs = acc.foregroundTimeMs.coerceAtMost(windowMs)
            val fgsTimeMs = if (rootEntry != null) {
                maxOf(rootEntry.fgsTimeMs, rootEntry.stateFgsMs).coerceAtMost(windowMs)
            } else {
                acc.foregroundServiceTimeMs.coerceAtMost(windowMs)
            }

            val bgNetEstimatedMs = if (bgNetBytes >= 16_384L) {
                // Conservative active radio-tail window for verified background network traffic
                ((bgNetBytes / 65_536.0) * 1_000.0).toLong().coerceIn(2_000L, 10L * 60_000L)
            } else 0L

            // Accurate active background duration calculation:
            // Avoid counting passive RAM residency (`stateBgMs` while frozen/sleeping) or summing
            // overlapping service lifetimes as active background time.
            val backgroundTimeMs = if (rootEntry != null) {
                val activeWorkBgMs = maxOf(
                    wakelockTimeMs,
                    bgCpuMs,
                    jobTimeMs + syncTimeMs
                ).coerceAtMost(windowMs)
                val inferredStateBgMs = if (bgCpuMs >= 500L && rootEntry.stateBgMs > 0L) {
                    (bgCpuMs * 3L).coerceAtMost(rootEntry.stateBgMs)
                } else 0L
                maxOf(fgsTimeMs, activeWorkBgMs, inferredStateBgMs, bgNetEstimatedMs)
                    .coerceAtMost(windowMs)
            } else {
                maxOf(
                    fgsTimeMs,
                    wakelockTimeMs + acc.nonTopVisibleTimeMs,
                    bgNetEstimatedMs
                ).coerceAtMost(windowMs)
            }

            val screenOffTimeMs = when {
                bgWakelockTimeMs > 0L -> maxOf(bgWakelockTimeMs, jobTimeMs + syncTimeMs, bgCpuMs)
                    .coerceAtMost(windowMs)
                screenOnTimeMs == 0L -> backgroundTimeMs
                else -> maxOf(wakelockTimeMs, jobTimeMs + syncTimeMs, bgCpuMs)
                    .coerceAtMost(windowMs)
            }
            val totalUsageTimeMs = screenOnTimeMs + backgroundTimeMs

            val estimatedMah = when {
                rootEntry != null && rootEntry.powerSplitAvailable && rootEntry.powerSplitTotalMah > 0.0 -> {
                    rootEntry.powerSplitTotalMah
                }
                rootEntry != null && rootEntry.powerMah > 0.0 -> {
                    rootEntry.powerMah
                }
                rootEntry != null && rootEntry.powerSplitTotalMah > 0.0 -> {
                    rootEntry.powerSplitTotalMah
                }
                else -> {
                    val baseDrainMa = abs(avgDeviceCurrentMa).coerceIn(140.0, 950.0)
                    val fgHours = screenOnTimeMs / 3_600_000.0
                    val fgsHours = fgsTimeMs / 3_600_000.0
                    val otherBgHours = (backgroundTimeMs - fgsTimeMs).coerceAtLeast(0L) / 3_600_000.0
                    val wlHours = wakelockTimeMs / 3_600_000.0
                    val bgCpuHours = bgCpuMs / 3_600_000.0
                    val jobSyncHours = (jobTimeMs + syncTimeMs) / 3_600_000.0
                    val netMb = (rxBytes + txBytes) / (1024.0 * 1024.0)
                    val bgNetMb = bgNetBytes / (1024.0 * 1024.0)
                    (fgHours * baseDrainMa * 0.72) +
                        (fgsHours * 12.0) +
                        (otherBgHours * 6.0) +
                        (wlHours * 60.0) +
                        (bgCpuHours * 210.0) +
                        (jobSyncHours * 35.0) +
                        (netMb * 0.045) +
                        (bgNetMb * 0.025)
                }
            }

            // Attribute background portion of mAh:
            // Prefer Android BatteryUsageStats' exact kernel fg/bg/fgs/cached energy split when available;
            // otherwise use a conservative workload-weighted fallback that avoids over-penalizing idle FGS.
            val backgroundEstimatedMah = when {
                estimatedMah <= 0.0 -> 0.0
                rootEntry != null && rootEntry.powerSplitAvailable -> {
                    (rootEntry.powerBgMah + rootEntry.powerFgsMah + rootEntry.powerCachedMah)
                        .coerceIn(0.0, estimatedMah)
                }
                screenOnTimeMs == 0L && (backgroundTimeMs > 0L || bgCpuMs > 0L || bgNetBytes > 0L || wakelockTimeMs > 0L) -> estimatedMah
                backgroundTimeMs == 0L && bgCpuMs == 0L && wakelockTimeMs == 0L && bgNetBytes == 0L -> 0.0
                else -> {
                    val fgWeight = (screenOnTimeMs / 3_600_000.0) * 1.0 +
                        (cpuFgMs / 3_600_000.0) * 2.0
                    val otherBgMs = (backgroundTimeMs - fgsTimeMs).coerceAtLeast(0L)
                    val bgWeight = (fgsTimeMs / 3_600_000.0) * 0.08 +
                        (otherBgMs / 3_600_000.0) * 0.04 +
                        (wakelockTimeMs / 3_600_000.0) * 0.80 +
                        (bgCpuMs / 3_600_000.0) * 2.0 +
                        ((jobTimeMs + syncTimeMs) / 3_600_000.0) * 0.30 +
                        (bgNetBytes / (1024.0 * 1024.0)) * 0.002
                    val totalWeight = fgWeight + bgWeight
                    if (totalWeight > 0.0) {
                        (estimatedMah * (bgWeight / totalWeight)).coerceIn(0.0, estimatedMah)
                    } else 0.0
                }
            }

            val hasActivity = totalUsageTimeMs >= 1_000L ||
                fgsTimeMs >= 1_000L ||
                (cpuUserMs + cpuSystemMs) >= 500L ||
                wakelockTimeMs >= 500L ||
                jobTimeMs >= 500L ||
                syncTimeMs >= 500L ||
                bgNetBytes >= 16_384L ||
                hasActiveWakelock ||
                estimatedMah >= 0.05

            if (!hasActivity) return@mapNotNull null

            val bucketLabel = resolveStandbyBucket(acc.packageName)
            val batteryCapacityPct = ((estimatedMah / effectiveBatteryMah) * 100.0)
                .toFloat().coerceIn(0f, 100f)

            val dataSource = when {
                rootEntry != null && rootEntry.powerSplitAvailable -> "BatteryStats (Kernel Split)"
                rootEntry != null -> "BatteryStats"
                netStats != null -> "Usage & NetStats"
                else -> "UsageStats"
            }

            AppUsageTelemetry(
                packageName = acc.packageName,
                appName = appName,
                uid = uid,
                isSystemApp = isSystem,
                totalUsageTimeMs = totalUsageTimeMs,
                screenOnTimeMs = screenOnTimeMs,
                screenOffTimeMs = screenOffTimeMs,
                foregroundTimeMs = screenOnTimeMs,
                backgroundTimeMs = backgroundTimeMs,
                foregroundServiceTimeMs = fgsTimeMs,
                lastTimeUsedMs = acc.lastTimeUsedMs,
                launchCount = acc.launchCount,
                cpuUserMs = cpuUserMs,
                cpuSystemMs = cpuSystemMs,
                bgCpuMs = bgCpuMs,
                jobTimeMs = jobTimeMs,
                jobCount = jobCount,
                syncTimeMs = syncTimeMs,
                syncCount = syncCount,
                wakelockTimeMs = wakelockTimeMs,
                wakelockCount = wakelockCount,
                wakelockDetails = combinedLockDetails,
                hasActiveWakelock = hasActiveWakelock,
                rxBytes = rxBytes,
                txBytes = txBytes,
                bgNetworkBytes = bgNetBytes,
                estimatedMah = estimatedMah,
                backgroundEstimatedMah = backgroundEstimatedMah,
                estimatedPercent = 0f,
                batteryCapacityPercent = batteryCapacityPct,
                standbyBucket = bucketLabel,
                isCurrentlyRunning = runningPackages.contains(acc.packageName),
                hasRootStats = rootEntry != null,
                backgroundDataSource = dataSource
            )
        }

        val totalMah = rawItems.sumOf { it.estimatedMah }.coerceAtLeast(0.01)
        val sorted = rawItems
            .map { item ->
                item.copy(
                    estimatedPercent = ((item.estimatedMah / totalMah) * 100.0).toFloat().coerceIn(0f, 100f)
                )
            }
            .sortedByDescending { it.estimatedMah }

        val kernelSplitCount = sorted.count { it.backgroundDataSource == "BatteryStats (Kernel Split)" }
        val rootStatsCount = sorted.count { it.hasRootStats }
        val fgMahSum = sorted.sumOf { it.foregroundEstimatedMah }
        val bgMahSum = sorted.sumOf { it.backgroundEstimatedMah }
        val shouldLog = (lastLoggedUseRoot != useRoot) ||
            (lastLoggedSplitCount != kernelSplitCount) ||
            (now - lastAppUsageLogMs >= 60_000L)
        if (shouldLog) {
            lastLoggedUseRoot = useRoot
            lastLoggedSplitCount = kernelSplitCount
            lastAppUsageLogMs = now
            val winMin = (windowMs / 60_000L).coerceAtLeast(1L)
            val winLabel = if (winMin >= 60L) "${winMin / 60L}h ${winMin % 60L}m" else "${winMin}m"
            AppLogger.telemetry(
                "AppUsage",
                String.format(
                    java.util.Locale.US,
                    "Sampled (root=%s): %d apps (rootStats=%d, kernelSplit=%d) · FG %.1f mAh · BG %.1f mAh · window %s",
                    useRoot,
                    sorted.size,
                    rootStatsCount,
                    kernelSplitCount,
                    fgMahSum,
                    bgMahSum,
                    winLabel
                )
            )
        }

        sorted
    }

    /**
     * Queries exact `UsageEvents` strictly inside `[start, now]` and properly credits intervals
     * that were already running before `start` (e.g. a Foreground Service started while plugged in
     * and stopped after unplug) without needing a background logger.
     */
    private fun collectUsageEvents(
        start: Long,
        now: Long,
        windowMs: Long,
        usageMap: MutableMap<String, UsageAccumulator>
    ) {
        runCatching {
            val events = usageStatsManager.queryEvents(start, now)
            val event = UsageEvents.Event()
            val fgResumedAt = mutableMapOf<String, Long>()
            val fgsStartedAt = mutableMapOf<String, Long>()
            val fgSeenInWindow = mutableSetOf<String>()
            val fgsSeenInWindow = mutableSetOf<String>()

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                val ts = event.timeStamp
                if (ts < start) continue
                val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                if (ts > acc.lastTimeUsedMs) acc.lastTimeUsedMs = ts

                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        acc.launchCount++
                        fgSeenInWindow.add(pkg)
                        fgResumedAt[pkg] = ts
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        val started = fgResumedAt.remove(pkg)
                        if (started != null && ts > started) {
                            acc.foregroundTimeMs += (ts - started)
                        } else if (fgSeenInWindow.add(pkg) && ts > start && (ts - start) <= MAX_UNPAIRED_OPEN_INTERVAL_MS) {
                            // Activity was already open right when the device unplugged
                            acc.foregroundTimeMs += (ts - start).coerceAtMost(windowMs)
                        }
                    }
                    UsageEvents.Event.FOREGROUND_SERVICE_START -> {
                        fgsSeenInWindow.add(pkg)
                        fgsStartedAt[pkg] = ts
                    }
                    UsageEvents.Event.FOREGROUND_SERVICE_STOP -> {
                        val started = fgsStartedAt.remove(pkg)
                        if (started != null && ts > started) {
                            acc.foregroundServiceTimeMs += (ts - started)
                        } else if (fgsSeenInWindow.add(pkg) && ts > start && (ts - start) <= MAX_UNPAIRED_OPEN_INTERVAL_MS) {
                            // Foreground service was already running right when the device unplugged
                            acc.foregroundServiceTimeMs += (ts - start).coerceAtMost(windowMs)
                        }
                    }
                }
            }

            // Close still-open foreground / FGS intervals up to `now`
            fgResumedAt.forEach { (pkg, started) ->
                if (now > started) {
                    val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                    acc.foregroundTimeMs += (now - started)
                    acc.lastTimeUsedMs = maxOf(acc.lastTimeUsedMs, now)
                }
            }
            fgsStartedAt.forEach { (pkg, started) ->
                if (now > started) {
                    val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                    acc.foregroundServiceTimeMs += (now - started)
                }
            }
        }
    }

    /**
     * Supplements `UsageEvents` with `UsageStatsManager.queryUsageStats(INTERVAL_BEST)` on Android 10+ (API 29+).
     * Catches continuously running Foreground Services (started before unplug and still active now, which produce
     * zero START/STOP events inside `[start, now]`) and non-top visible windows (PiP / split-screen), scaled by
     * bucket overlap so pre-unplug hours never bleed in.
     */
    private fun supplementFromUsageStats(
        start: Long,
        now: Long,
        windowMs: Long,
        usageMap: MutableMap<String, UsageAccumulator>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val statsList = usageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_BEST, start, now)
                ?: return
            val fgsByPkg = mutableMapOf<String, Long>()
            val nonTopVisByPkg = mutableMapOf<String, Long>()
            val lastUsedByPkg = mutableMapOf<String, Long>()

            for (us in statsList) {
                val pkg = us.packageName ?: continue
                if (us.lastTimeUsed < start) continue
                val bucketStart = us.firstTimeStamp
                val bucketEnd = us.lastTimeStamp.coerceAtMost(now)
                val bucketSpan = (bucketEnd - bucketStart).coerceAtLeast(1L)
                val overlapStart = maxOf(bucketStart, start)
                val overlapMs = (bucketEnd - overlapStart).coerceAtLeast(0L)
                if (overlapMs <= 0L) continue
                val ratio = (overlapMs.toDouble() / bucketSpan.toDouble()).coerceIn(0.0, 1.0)

                val fgsScaled = (us.totalTimeForegroundServiceUsed * ratio).toLong().coerceAtMost(windowMs)
                if (fgsScaled > 0L) {
                    fgsByPkg[pkg] = ((fgsByPkg[pkg] ?: 0L) + fgsScaled).coerceAtMost(windowMs)
                }

                val visExtra = (us.totalTimeVisible - us.totalTimeInForeground).coerceAtLeast(0L)
                val visExtraScaled = (visExtra * ratio).toLong().coerceAtMost(windowMs)
                if (visExtraScaled > 0L) {
                    nonTopVisByPkg[pkg] = ((nonTopVisByPkg[pkg] ?: 0L) + visExtraScaled).coerceAtMost(windowMs)
                }

                val prevLast = lastUsedByPkg[pkg] ?: 0L
                if (us.lastTimeUsed > prevLast) lastUsedByPkg[pkg] = us.lastTimeUsed
            }

            fgsByPkg.forEach { (pkg, statsFgsMs) ->
                if (statsFgsMs >= 1_000L) {
                    val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                    if (acc.foregroundServiceTimeMs == 0L) {
                        acc.foregroundServiceTimeMs = statsFgsMs
                    }
                    lastUsedByPkg[pkg]?.let { if (it > acc.lastTimeUsedMs) acc.lastTimeUsedMs = it }
                }
            }
            nonTopVisByPkg.forEach { (pkg, extraVisMs) ->
                if (extraVisMs >= 1_000L) {
                    val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                    acc.nonTopVisibleTimeMs = maxOf(acc.nonTopVisibleTimeMs, extraVisMs)
                }
            }
        }
    }

    /**
     * Queries Android's built-in `NetworkStatsManager` strictly for `[start, now]` without needing
     * any background logger or TrafficStats baseline. Separates background-state (`STATE_DEFAULT`)
     * network traffic from foreground traffic per UID.
     */
    @Suppress("DEPRECATION")
    private fun queryNetworkStatsByUid(start: Long, now: Long): Map<Int, UidNetworkUsage> {
        val mgr = networkStatsManager ?: return emptyMap()
        val result = mutableMapOf<Int, UidNetworkUsage>()

        fun accumulate(networkType: Int) {
            runCatching {
                val stats: NetworkStats = mgr.querySummary(networkType, null, start, now)
                try {
                    val bucket = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(bucket)
                        val uid = bucket.uid
                        if (uid < 0) continue
                        val rx = bucket.rxBytes.coerceAtLeast(0L)
                        val tx = bucket.txBytes.coerceAtLeast(0L)
                        if (rx == 0L && tx == 0L) continue
                        val entry = result.getOrPut(uid) { UidNetworkUsage() }
                        entry.rxBytes += rx
                        entry.txBytes += tx
                        if (bucket.state == NetworkStats.Bucket.STATE_DEFAULT) {
                            entry.bgRxBytes += rx
                            entry.bgTxBytes += tx
                        }
                    }
                } finally {
                    stats.close()
                }
            }
        }

        accumulate(ConnectivityManager.TYPE_WIFI)
        accumulate(ConnectivityManager.TYPE_MOBILE)
        return result
    }

    /**
     * Subtracts the unplug baseline snapshot if Android did not automatically reset `dumpsys batterystats`
     * (e.g. after a partial charge). Automatically clears the baseline if Android DID reset batterystats.
     */
    private fun applyUnplugBaselineIfApplicable(
        current: Map<String, RootUidStats>,
        sinceMs: Long
    ): Map<String, RootUidStats> {
        if (rootBaselineByPkg.isEmpty() || baselineUnpluggedAtMs <= 0L) return current
        if (abs(baselineUnpluggedAtMs - sinceMs) > 60_000L) return current

        val baseTotalMah = rootBaselineByPkg.values.sumOf {
            if (it.powerSplitTotalMah > 0.0) it.powerSplitTotalMah else it.powerMah
        }
        val curTotalMah = current.values.sumOf {
            if (it.powerSplitTotalMah > 0.0) it.powerSplitTotalMah else it.powerMah
        }
        if (baseTotalMah > 5.0 && curTotalMah < baseTotalMah * 0.65) {
            rootBaselineByPkg.clear()
            return current
        }

        val adjusted = mutableMapOf<String, RootUidStats>()
        for ((pkg, cur) in current) {
            val base = rootBaselineByPkg[pkg]
            if (base == null) {
                adjusted[pkg] = cur
            } else {
                val dMah = (cur.powerMah - base.powerMah).coerceAtLeast(0.0)
                val dSplitTotal = (cur.powerSplitTotalMah - base.powerSplitTotalMah).coerceAtLeast(0.0)
                val dFgMah = (cur.powerFgMah - base.powerFgMah).coerceAtLeast(0.0)
                val dBgMah = (cur.powerBgMah - base.powerBgMah).coerceAtLeast(0.0)
                val dFgsMah = (cur.powerFgsMah - base.powerFgsMah).coerceAtLeast(0.0)
                val dCachedMah = (cur.powerCachedMah - base.powerCachedMah).coerceAtLeast(0.0)
                val splitValid = cur.powerSplitAvailable && base.powerSplitAvailable
                val dCpuUser = (cur.cpuUserMs - base.cpuUserMs).coerceAtLeast(0L)
                val dCpuSys = (cur.cpuSystemMs - base.cpuSystemMs).coerceAtLeast(0L)
                val dCpuFg = (cur.cpuFgMs - base.cpuFgMs).coerceAtLeast(0L)
                val dFg = (cur.fgTimeMs - base.fgTimeMs).coerceAtLeast(0L)
                val dFgCnt = (cur.fgCount - base.fgCount).coerceAtLeast(0)
                val dFgs = (cur.fgsTimeMs - base.fgsTimeMs).coerceAtLeast(0L)
                val dStateTop = (cur.stateTopMs - base.stateTopMs).coerceAtLeast(0L)
                val dStateFgs = (cur.stateFgsMs - base.stateFgsMs).coerceAtLeast(0L)
                val dStateFg = (cur.stateFgMs - base.stateFgMs).coerceAtLeast(0L)
                val dStateBg = (cur.stateBgMs - base.stateBgMs).coerceAtLeast(0L)
                val dJobMs = (cur.jobTimeMs - base.jobTimeMs).coerceAtLeast(0L)
                val dJobCnt = (cur.jobCount - base.jobCount).coerceAtLeast(0)
                val dSyncMs = (cur.syncTimeMs - base.syncTimeMs).coerceAtLeast(0L)
                val dSyncCnt = (cur.syncCount - base.syncCount).coerceAtLeast(0)
                val dBgSvcMs = (cur.bgServiceTimeMs - base.bgServiceTimeMs).coerceAtLeast(0L)
                val dWl = (cur.wakelockTimeMs - base.wakelockTimeMs).coerceAtLeast(0L)
                val dBgWl = (cur.bgWakelockTimeMs - base.bgWakelockTimeMs).coerceAtLeast(0L)
                val dWlCnt = (cur.wakelockCount - base.wakelockCount).coerceAtLeast(0)
                val dRx = (cur.rxBytes - base.rxBytes).coerceAtLeast(0L)
                val dTx = (cur.txBytes - base.txBytes).coerceAtLeast(0L)

                if (dMah > 0.01 || dSplitTotal > 0.01 || dCpuUser > 0L || dCpuSys > 0L || dFg > 0L ||
                    dFgs > 0L || dStateBg > 0L || dJobMs > 0L || dSyncMs > 0L || dBgSvcMs > 0L || dWl > 0L
                ) {
                    val baseWlByName = base.wakelockDetails.associateBy { it.name }
                    val dWlDetails = cur.wakelockDetails.mapNotNull { detail ->
                        val prev = baseWlByName[detail.name]
                        val deltaMs = (detail.durationMs - (prev?.durationMs ?: 0L)).coerceAtLeast(0L)
                        val deltaCnt = (detail.count - (prev?.count ?: 0)).coerceAtLeast(0)
                        if (deltaMs > 0L || deltaCnt > 0) AppWakelockDetail(detail.name, deltaMs, deltaCnt) else null
                    }.toMutableList()

                    adjusted[pkg] = RootUidStats(
                        uid = cur.uid,
                        powerMah = dMah,
                        powerSplitAvailable = splitValid,
                        powerSplitTotalMah = dSplitTotal,
                        powerFgMah = dFgMah,
                        powerBgMah = dBgMah,
                        powerFgsMah = dFgsMah,
                        powerCachedMah = dCachedMah,
                        cpuUserMs = dCpuUser,
                        cpuSystemMs = dCpuSys,
                        cpuFgMs = dCpuFg,
                        fgTimeMs = dFg,
                        fgCount = dFgCnt,
                        fgsTimeMs = dFgs,
                        stateTopMs = dStateTop,
                        stateFgsMs = dStateFgs,
                        stateFgMs = dStateFg,
                        stateBgMs = dStateBg,
                        jobTimeMs = dJobMs,
                        jobCount = dJobCnt,
                        syncTimeMs = dSyncMs,
                        syncCount = dSyncCnt,
                        bgServiceTimeMs = dBgSvcMs,
                        wakelockTimeMs = dWl,
                        bgWakelockTimeMs = dBgWl,
                        wakelockCount = dWlCnt,
                        wakelockDetails = dWlDetails,
                        rxBytes = dRx,
                        txBytes = dTx
                    )
                }
            }
        }
        return adjusted
    }

    private fun resolveApplicationInfo(pkg: String): ApplicationInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(pkg, 0)
        }
    }.getOrNull()

    private fun resolveStandbyBucket(pkg: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "Standard"
        if (pkg != context.packageName) return "Tracked"
        return when (usageStatsManager.appStandbyBucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "Active"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "Working Set"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "Frequent"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "Rare"
            UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> "Restricted"
            else -> "Standard"
        }
    }

    /**
     * Parses `dumpsys batterystats --charged --checkin` strictly for `l` (since last charge / unplug)
     * records, AND runs a second fast toybox-compatible `grep -iE` pass on `dumpsys batterystats --charged`
     * to extract Android's exact `Uid <token>: <total> fg: ... bg: ... fgs: ... cached: ...` kernel
     * energy split without relying on `awk` (often absent on AOSP toybox) or risking full-history timeouts.
     */
    private suspend fun parseRootBatteryStatsCheckin(): RootCheckinResult {
        var checkinRes = rootShell.execSu("dumpsys batterystats --charged --checkin", timeoutMs = 8000L)
        if (!checkinRes.isSuccess || checkinRes.stdout.isBlank()) {
            checkinRes = rootShell.execSu("dumpsys batterystats --checkin", timeoutMs = 8000L)
        }
        if (!checkinRes.isSuccess || checkinRes.stdout.isBlank()) {
            AppLogger.warn(
                "AppUsage",
                "Root batterystats --checkin failed (exit=${checkinRes.exitCode}, err=${checkinRes.stderr.ifBlank { "empty" }})"
            )
            return RootCheckinResult(emptyMap(), null)
        }

        val uidToPackage = mutableMapOf<Int, String>()
        val statsByUid = mutableMapOf<Int, RootUidStats>()
        var batteryRealtimeMs: Long? = null

        checkinRes.stdout.lineSequence().forEach { rawLine ->
            val cols = rawLine.split(',')
            if (cols.size < 5) return@forEach
            val uid = cols[1].toIntOrNull() ?: return@forEach
            val category = cols[2]
            val section = cols[3]

            // UID mappings appear under 'i' (info)
            if (section == "uid") {
                val mappedUid = cols.getOrNull(4)?.toIntOrNull() ?: uid
                val pkg = cols.getOrNull(5)?.trim().orEmpty()
                if (pkg.isNotBlank() && !uidToPackage.containsKey(mappedUid)) {
                    uidToPackage[mappedUid] = pkg
                }
                return@forEach
            }

            if (category != "l") return@forEach

            // Global unplugged realtime (`0,l,bt,<which>,<batteryRealtimeMs>,<batteryUptimeMs>,...`)
            if (uid == 0 && section == "bt") {
                val btRt = cols.getOrNull(5)?.toLongOrNull()
                if (btRt != null && btRt > 0L) {
                    batteryRealtimeMs = btRt
                }
                return@forEach
            }

            if (uid <= 0) return@forEach

            when (section) {
                "pwi" -> {
                    val label = cols.getOrNull(4).orEmpty()
                    val mah = cols.getOrNull(5)?.toDoubleOrNull() ?: 0.0
                    if (label == "uid" && mah > 0.0) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.powerMah += mah
                    }
                }
                "st" -> {
                    // UID process state durations (ms) tracked by Android AMS/BatteryStats:
                    // API 29+ (7 states): top, fgs, fg, bg, topSleep, heavyWeight, cached
                    // API 28  (6 states): top, fgs, topSleep, fg, bg, cached
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    when {
                        cols.size >= 11 -> {
                            entry.stateTopMs += (cols[4].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateFgsMs += (cols[5].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateFgMs += (cols[6].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateBgMs += (cols[7].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                        }
                        cols.size == 10 -> {
                            entry.stateTopMs += (cols[4].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateFgsMs += (cols[5].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateFgMs += (cols[7].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateBgMs += (cols[8].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                        }
                        cols.size >= 7 -> {
                            entry.stateTopMs += (cols[4].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateFgMs += (cols[5].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                            entry.stateBgMs += (cols[6].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                        }
                    }
                }
                "cpu" -> {
                    val userMs = (cols.getOrNull(4)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val sysMs = (cols.getOrNull(5)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val fgCpuMs = (cols.getOrNull(6)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.cpuUserMs += userMs
                    entry.cpuSystemMs += sysMs
                    entry.cpuFgMs += fgCpuMs
                }
                "fg" -> {
                    val ms = (cols.getOrNull(4)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val cnt = (cols.getOrNull(5)?.toIntOrNull() ?: 0).coerceAtLeast(0)
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.fgTimeMs += ms
                    entry.fgCount += cnt
                }
                "fgs" -> {
                    val ms = (cols.getOrNull(4)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.fgsTimeMs += ms
                }
                "jb" -> {
                    // 9,<uid>,l,jb,<jobName>,<totalTimeMs>,<count>[,<bgTimeMs>,<bgCount>]
                    val jobMs = (cols.getOrNull(5)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val jobCnt = (cols.getOrNull(6)?.toIntOrNull() ?: 0).coerceAtLeast(0)
                    if (jobMs > 0L || jobCnt > 0) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.jobTimeMs += jobMs
                        entry.jobCount += jobCnt
                    }
                }
                "sy" -> {
                    // 9,<uid>,l,sy,<syncName>,<totalTimeMs>,<count>[,<bgTimeMs>,<bgCount>]
                    val syncMs = (cols.getOrNull(5)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val syncCnt = (cols.getOrNull(6)?.toIntOrNull() ?: 0).coerceAtLeast(0)
                    if (syncMs > 0L || syncCnt > 0) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.syncTimeMs += syncMs
                        entry.syncCount += syncCnt
                    }
                }
                "apk" -> {
                    // 9,<uid>,l,apk,<wakeups>,<pkgName>,<serviceName>,<startTimeMs>,<starts>,<launches>
                    // Track max single-service span instead of summing concurrent service lifetimes
                    val svcStartMs = (cols.getOrNull(7)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    if (svcStartMs > 0L) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.bgServiceTimeMs = maxOf(entry.bgServiceTimeMs, svcStartMs)
                    }
                }
                "wl" -> {
                    // AOSP checkin format:
                    // 9,<uid>,l,wl,"<name>",<fullMs>,f,<fullCnt>,...,<partMs>,p,<partCnt>,...,<bgPartMs>,bp,<bgPartCnt>,...
                    val wlName = cols.getOrNull(4)?.trim()?.removeSurrounding("\"").orEmpty()
                        .ifBlank { "partial_wakelock" }
                    val pIdx = findCheckinTokenIndex(cols, "p")
                    val bpIdx = findCheckinTokenIndex(cols, "bp")

                    val pMs = if (pIdx >= 6) (cols.getOrNull(pIdx - 1)?.toLongOrNull() ?: 0L).coerceAtLeast(0L) else 0L
                    val pCnt = if (pIdx >= 6) (cols.getOrNull(pIdx + 1)?.toIntOrNull() ?: 0).coerceAtLeast(0) else 0
                    val bpMs = if (bpIdx >= 6) (cols.getOrNull(bpIdx - 1)?.toLongOrNull() ?: 0L).coerceAtLeast(0L) else 0L
                    val bpCnt = if (bpIdx >= 6) (cols.getOrNull(bpIdx + 1)?.toIntOrNull() ?: 0).coerceAtLeast(0) else 0

                    val effectiveMs = if (pIdx >= 6) pMs else bpMs
                    val effectiveCnt = if (pIdx >= 6) pCnt else bpCnt
                    if (effectiveMs > 0L || effectiveCnt > 0 || bpMs > 0L) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.wakelockTimeMs += effectiveMs
                        entry.bgWakelockTimeMs += bpMs
                        entry.wakelockCount += effectiveCnt
                        if (effectiveMs > 0L || effectiveCnt > 0) {
                            entry.wakelockDetails += AppWakelockDetail(wlName, effectiveMs, effectiveCnt)
                        }
                    }
                }
                "nt" -> {
                    val mobRx = (cols.getOrNull(4)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val mobTx = (cols.getOrNull(5)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val wifiRx = (cols.getOrNull(6)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val wifiTx = (cols.getOrNull(7)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.rxBytes += mobRx + wifiRx
                    entry.txBytes += mobTx + wifiTx
                }
            }
        }

        // Second fast independent call: extract Android's exact `Estimated power use (mAh):` Uid lines
        // using universal toybox `grep -iE` (matches both `Uid u0a124:` and `UID u0a124:`).
        val powerCmd = "dumpsys batterystats --charged | grep -iE 'Estimated power use|Uid [0-9a-zA-Z]+:'"
        val powerRes = rootShell.execSu(powerCmd, timeoutMs = 8000L)
        if (powerRes.stdout.isNotBlank()) {
            var seenPowerHeader = false
            for (rawLine in powerRes.stdout.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.contains("Estimated power use", ignoreCase = true)) {
                    if (seenPowerHeader) break
                    seenPowerHeader = true
                    continue
                }
                if (seenPowerHeader) {
                    parseEstimatedPowerUseLine(trimmed, statsByUid)
                }
            }
        } else if (powerRes.exitCode != 0 && powerRes.exitCode != 1) {
            AppLogger.warn(
                "AppUsage",
                "Power split probe skipped (exit=${powerRes.exitCode}, err=${powerRes.stderr.ifBlank { "none" }})"
            )
        }

        val byPackage = mutableMapOf<String, RootUidStats>()
        for ((uid, entry) in statsByUid) {
            val pkg = uidToPackage[uid]
                ?: runCatching { packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
                ?: continue
            byPackage[pkg] = entry
        }
        return RootCheckinResult(statsByPackage = byPackage, batteryRealtimeMs = batteryRealtimeMs)
    }

    private fun findCheckinTokenIndex(cols: List<String>, token: String): Int {
        for (i in 6 until cols.size) {
            if (cols[i] == token) return i
        }
        return -1
    }

    /**
     * Parses a single line from `dumpsys batterystats`'s `Estimated power use (mAh):` block, e.g.:
     * `Uid u0a124: 4.16 fg: 0.00225 bg: 0.161 fgs: 0.00903 cached: 2.65 ( screen=1.14 cpu=1.30 ... )`
     * Also supports parenthesized `:fg=`/`:bg=`/`:fgs=`/`:cached=` sub-component fallbacks.
     */
    private fun parseEstimatedPowerUseLine(
        line: String,
        statsByUid: MutableMap<Int, RootUidStats>
    ) {
        val headerMatch = POWER_USE_UID_HEADER_REGEX.find(line) ?: return
        val uidToken = headerMatch.groupValues[1]
        val totalMah = headerMatch.groupValues[2].toDoubleOrNull()?.coerceAtLeast(0.0) ?: return
        val uid = parseBatteryStatsUid(uidToken) ?: return
        if (uid <= 0) return

        // 1. Primary: inspect the header summary before `(` (`fg: ... bg: ... fgs: ... cached: ...`)
        val headerSection = line.substringBefore('(')
        var fgMah = 0.0
        var bgMah = 0.0
        var fgsMah = 0.0
        var cachedMah = 0.0
        var hasStateSplit = false

        POWER_USE_STATE_REGEX.findAll(headerSection).forEach { m ->
            val stateKey = m.groupValues[1].lowercase(java.util.Locale.US)
            val value = m.groupValues[2].toDoubleOrNull()?.coerceAtLeast(0.0) ?: return@forEach
            hasStateSplit = true
            when (stateKey) {
                "fg" -> fgMah += value
                "bg" -> bgMah += value
                "fgs" -> fgsMah += value
                "cached" -> cachedMah += value
            }
        }

        // 2. Fallback: if ROM omitted header state totals, aggregate `:fg=`/`:bg=`/`:fgs=`/`:cached=` inside `(...)`
        if (!hasStateSplit && line.contains('(')) {
            val detailSection = line.substringAfter('(')
            POWER_USE_COMPONENT_STATE_REGEX.findAll(detailSection).forEach { m ->
                val stateKey = m.groupValues[1].lowercase(java.util.Locale.US)
                val value = m.groupValues[2].toDoubleOrNull()?.coerceAtLeast(0.0) ?: return@forEach
                hasStateSplit = true
                when (stateKey) {
                    "fg" -> fgMah += value
                    "bg" -> bgMah += value
                    "fgs" -> fgsMah += value
                    "cached" -> cachedMah += value
                }
            }
        }

        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
        entry.powerSplitTotalMah = totalMah
        if (hasStateSplit) {
            entry.powerSplitAvailable = true
            entry.powerFgMah = fgMah
            entry.powerBgMah = bgMah
            entry.powerFgsMah = fgsMah
            entry.powerCachedMah = cachedMah
        }
    }

    /**
     * Converts Android `UserHandle.formatUid` tokens (`u0a124`, `u10s1000`, `u0i12`, `u0ai5`, `u0as12`, `1000`)
     * into numeric Linux UIDs.
     */
    private fun parseBatteryStatsUid(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        val m = FORMATTED_UID_REGEX.matchEntire(token.lowercase(java.util.Locale.US)) ?: return null
        val userId = m.groupValues[1].toIntOrNull() ?: return null
        val kind = m.groupValues[2]
        val offset = m.groupValues[3].toIntOrNull() ?: return null
        val baseAppId = when (kind) {
            "a" -> 10_000 + offset
            "s" -> offset
            "i" -> 99_000 + offset
            "ai" -> 90_000 + offset
            "as" -> 20_000 + offset
            else -> return null
        }
        return userId * 100_000 + baseAppId
    }

    private data class RootCheckinResult(
        val statsByPackage: Map<String, RootUidStats>,
        val batteryRealtimeMs: Long?
    )

    private data class UidNetworkUsage(
        var rxBytes: Long = 0L,
        var txBytes: Long = 0L,
        var bgRxBytes: Long = 0L,
        var bgTxBytes: Long = 0L
    )

    private data class UsageAccumulator(
        val packageName: String,
        var foregroundTimeMs: Long = 0L,
        var foregroundServiceTimeMs: Long = 0L,
        var nonTopVisibleTimeMs: Long = 0L,
        var lastTimeUsedMs: Long = 0L,
        var launchCount: Int = 0,
        var rootEntry: RootUidStats? = null
    )

    private data class RootUidStats(
        val uid: Int,
        var powerMah: Double = 0.0,
        var powerSplitAvailable: Boolean = false,
        var powerSplitTotalMah: Double = 0.0,
        var powerFgMah: Double = 0.0,
        var powerBgMah: Double = 0.0,
        var powerFgsMah: Double = 0.0,
        var powerCachedMah: Double = 0.0,
        var cpuUserMs: Long = 0L,
        var cpuSystemMs: Long = 0L,
        var cpuFgMs: Long = 0L,
        var fgTimeMs: Long = 0L,
        var fgCount: Int = 0,
        var fgsTimeMs: Long = 0L,
        var stateTopMs: Long = 0L,
        var stateFgsMs: Long = 0L,
        var stateFgMs: Long = 0L,
        var stateBgMs: Long = 0L,
        var jobTimeMs: Long = 0L,
        var jobCount: Int = 0,
        var syncTimeMs: Long = 0L,
        var syncCount: Int = 0,
        var bgServiceTimeMs: Long = 0L,
        var wakelockTimeMs: Long = 0L,
        var bgWakelockTimeMs: Long = 0L,
        var wakelockCount: Int = 0,
        val wakelockDetails: MutableList<AppWakelockDetail> = mutableListOf(),
        var rxBytes: Long = 0L,
        var txBytes: Long = 0L
    )

    private companion object {
        const val MAX_UNPAIRED_OPEN_INTERVAL_MS = 15L * 60_000L

        @Volatile
        private var lastAppUsageLogMs: Long = 0L
        @Volatile
        private var lastLoggedUseRoot: Boolean? = null
        @Volatile
        private var lastLoggedSplitCount: Int = -1

        val POWER_USE_UID_HEADER_REGEX = Regex(
            """^\s*Uid\s+([0-9a-zA-Z]+):\s*([0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)""",
            RegexOption.IGNORE_CASE
        )
        val POWER_USE_STATE_REGEX = Regex(
            """\b(fg|bg|fgs|cached):\s*([0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)""",
            RegexOption.IGNORE_CASE
        )
        val POWER_USE_COMPONENT_STATE_REGEX = Regex(
            """:(fg|bg|fgs|cached)=([0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)""",
            RegexOption.IGNORE_CASE
        )
        val FORMATTED_UID_REGEX = Regex("""u(\d+)(ai|as|a|s|i)(\d+)""")
    }
}
