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
 *  - Root `dumpsys batterystats --checkin` (`l` = since last unplugged):
 *      • `0,l,bt` exact unplugged realtime window (works even if VoltScope was closed at unplug)
 *      • `st` UID process state times (TOP, FGS, BACKGROUND — matching Android Settings)
 *      • `cpu` foreground vs background CPU split (`user + sys - fgCpu`)
 *      • `jb` JobScheduler background jobs & `sy` SyncAdapter syncs
 *      • `apk` background service runtimes & wakeup counts
 *      • `fgs`, `fg`, `wl` (partial wakelocks), `nt` (network), `pwi` (PowerProfile mAh)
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
        val windowMs = (now - effectiveStart).coerceAtLeast(1_000L)

        val rootParsed = applyUnplugBaselineIfApplicable(rootCheckin.statsByPackage, effectiveStart)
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
        for ((pkg, rootEntry) in rootParsed) {
            val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
            val rootFgWallMs = maxOf(rootEntry.fgTimeMs, rootEntry.stateTopMs)
            if (acc.foregroundTimeMs == 0L && rootFgWallMs > 0L) {
                acc.foregroundTimeMs = rootFgWallMs.coerceAtMost(windowMs)
            }
            val rootFgsMs = maxOf(rootEntry.fgsTimeMs, rootEntry.stateFgsMs)
            if (rootFgsMs > acc.foregroundServiceTimeMs) {
                acc.foregroundServiceTimeMs = rootFgsMs.coerceAtMost(windowMs)
            }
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
            val wakelockCount = maxOf(
                rootEntry?.wakelockCount ?: 0,
                activeLocksForApp.size
            )
            val hasActiveWakelock = activeLocksForApp.isNotEmpty()

            val screenOnTimeMs = acc.foregroundTimeMs.coerceAtMost(windowMs)
            val fgsTimeMs = maxOf(
                acc.foregroundServiceTimeMs,
                rootEntry?.fgsTimeMs ?: 0L,
                rootEntry?.stateFgsMs ?: 0L
            ).coerceAtMost(windowMs)

            // Accurate logger-free background duration calculation:
            // - Root: Android's kernel-tracked UID process state (PROCESS_STATE_BACKGROUND + FGS),
            //   or active background work floor (wakelocks + JobScheduler + SyncAdapter + bg CPU + bg services).
            // - Non-root: FGS (UsageEvents + API 29+ UsageStats) + non-top visible (PiP/overlay) +
            //   background network transfer active window (NetworkStatsManager STATE_DEFAULT).
            val backgroundTimeMs = if (rootEntry != null) {
                val stateBgMs = (rootEntry.stateBgMs + maxOf(rootEntry.stateFgsMs, rootEntry.fgsTimeMs))
                    .coerceAtMost(windowMs)
                val workBgMs = (wakelockTimeMs + jobTimeMs + syncTimeMs + bgCpuMs)
                    .coerceAtMost(windowMs)
                val serviceBgMs = rootEntry.bgServiceTimeMs.coerceAtMost(windowMs)
                maxOf(fgsTimeMs, stateBgMs, workBgMs, serviceBgMs).coerceAtMost(windowMs)
            } else {
                val bgNetEstimatedMs = if (bgNetBytes >= 16_384L) {
                    // Conservative active radio-tail window for verified background network traffic
                    ((bgNetBytes / 65_536.0) * 1_000.0).toLong().coerceIn(2_000L, 10L * 60_000L)
                } else 0L
                maxOf(
                    fgsTimeMs,
                    wakelockTimeMs + acc.nonTopVisibleTimeMs,
                    bgNetEstimatedMs
                ).coerceAtMost(windowMs)
            }

            val screenOffTimeMs = maxOf(wakelockTimeMs, backgroundTimeMs).coerceAtMost(windowMs)
            val totalUsageTimeMs = screenOnTimeMs + backgroundTimeMs

            val estimatedMah = if (rootEntry != null && rootEntry.powerMah > 0.0) {
                rootEntry.powerMah
            } else {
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
                    (fgsHours * 52.0) +
                    (otherBgHours * 26.0) +
                    (wlHours * 65.0) +
                    (bgCpuHours * 220.0) +
                    (jobSyncHours * 40.0) +
                    (netMb * 0.045) +
                    (bgNetMb * 0.025)
            }

            // Attribute background portion of mAh based on relative foreground vs background workload
            val backgroundEstimatedMah = when {
                estimatedMah <= 0.0 -> 0.0
                screenOnTimeMs == 0L && (backgroundTimeMs > 0L || bgCpuMs > 0L || bgNetBytes > 0L) -> estimatedMah
                backgroundTimeMs == 0L && bgCpuMs == 0L && wakelockTimeMs == 0L && bgNetBytes == 0L -> 0.0
                else -> {
                    val fgWeight = (screenOnTimeMs / 3_600_000.0) * 1.0 +
                        (cpuFgMs / 3_600_000.0) * 1.8
                    val otherBgMs = (backgroundTimeMs - fgsTimeMs).coerceAtLeast(0L)
                    val bgWeight = (fgsTimeMs / 3_600_000.0) * 0.25 +
                        (otherBgMs / 3_600_000.0) * 0.12 +
                        (wakelockTimeMs / 3_600_000.0) * 0.65 +
                        (bgCpuMs / 3_600_000.0) * 1.8 +
                        ((jobTimeMs + syncTimeMs) / 3_600_000.0) * 0.35 +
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
        rawItems
            .map { item ->
                item.copy(
                    estimatedPercent = ((item.estimatedMah / totalMah) * 100.0).toFloat().coerceIn(0f, 100f)
                )
            }
            .sortedByDescending { it.estimatedMah }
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
                        } else if (fgSeenInWindow.add(pkg) && ts > start) {
                            // Activity was already open when the device unplugged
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
                        } else if (fgsSeenInWindow.add(pkg) && ts > start) {
                            // Foreground service was already running when the device unplugged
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

        val baseTotalMah = rootBaselineByPkg.values.sumOf { it.powerMah }
        val curTotalMah = current.values.sumOf { it.powerMah }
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
                val dWlCnt = (cur.wakelockCount - base.wakelockCount).coerceAtLeast(0)
                val dRx = (cur.rxBytes - base.rxBytes).coerceAtLeast(0L)
                val dTx = (cur.txBytes - base.txBytes).coerceAtLeast(0L)

                if (dMah > 0.01 || dCpuUser > 0L || dCpuSys > 0L || dFg > 0L || dFgs > 0L ||
                    dStateBg > 0L || dJobMs > 0L || dSyncMs > 0L || dBgSvcMs > 0L || dWl > 0L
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
     * Parses `dumpsys batterystats --checkin` strictly for `l` (since last charge / unplug) records,
     * including UID process states (`st`), foreground/background CPU (`cpu`), JobScheduler (`jb`),
     * SyncAdapter (`sy`), background services (`apk`), wakelocks (`wl`), network (`nt`), and power (`pwi`),
     * plus the global unplugged realtime (`0,l,bt`).
     */
    private suspend fun parseRootBatteryStatsCheckin(): RootCheckinResult {
        val res = rootShell.execSu("dumpsys batterystats --checkin", timeoutMs = 5500L)
        if (!res.isSuccess || res.stdout.isBlank()) return RootCheckinResult(emptyMap(), null)

        val uidToPackage = mutableMapOf<Int, String>()
        val statsByUid = mutableMapOf<Int, RootUidStats>()
        var batteryRealtimeMs: Long? = null

        res.stdout.lineSequence().forEach { line ->
            val cols = line.split(',')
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
                    val svcStartMs = (cols.getOrNull(7)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    if (svcStartMs > 0L) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.bgServiceTimeMs += svcStartMs
                    }
                }
                "wl" -> {
                    val wlName = cols.getOrNull(4)?.trim()?.removeSurrounding("\"").orEmpty().ifBlank { "partial_wakelock" }
                    val pIdx = cols.indexOf("p").takeIf { it >= 0 } ?: cols.indexOf("bp")
                    if (pIdx >= 0) {
                        val wlMs = (cols.getOrNull(pIdx + 1)?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                        val wlCnt = (cols.getOrNull(pIdx + 2)?.toIntOrNull() ?: 0).coerceAtLeast(0)
                        if (wlMs > 0L || wlCnt > 0) {
                            val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                            entry.wakelockTimeMs += wlMs
                            entry.wakelockCount += wlCnt
                            entry.wakelockDetails += AppWakelockDetail(wlName, wlMs, wlCnt)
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

        val byPackage = mutableMapOf<String, RootUidStats>()
        for ((uid, entry) in statsByUid) {
            val pkg = uidToPackage[uid]
                ?: runCatching { packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
                ?: continue
            byPackage[pkg] = entry
        }
        return RootCheckinResult(statsByPackage = byPackage, batteryRealtimeMs = batteryRealtimeMs)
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
        var wakelockCount: Int = 0,
        val wakelockDetails: MutableList<AppWakelockDetail> = mutableListOf(),
        var rxBytes: Long = 0L,
        var txBytes: Long = 0L
    )
}
