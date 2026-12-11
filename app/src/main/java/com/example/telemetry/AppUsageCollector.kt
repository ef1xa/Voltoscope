package com.example.telemetry

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Collects real per-app battery & usage telemetry strictly since the last unplug event:
 *  - Exact Foreground (Screen On) & Foreground Service durations via UsageEvents since unplug
 *  - Root `dumpsys batterystats --checkin` since-last-charge (`l`) mAh, CPU, wakelocks & network
 *  - Automatic partial-charge unplug baseline subtraction so app usage resets to 0 on unplug
 */
class AppUsageCollector(
    private val context: Context,
    private val rootShell: RootShellExecutor
) {
    private val usageStatsManager =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val appOpsManager =
        context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val packageManager = context.packageManager

    // Baseline snapshots captured immediately when unplugging from charger so partial charges
    // (where Android does not reset dumpsys batterystats or boot-wide TrafficStats) still start at 0.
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
     * Called immediately when the device unplugs from charger.
     * Captures current root batterystats & UID network counters as zero-baselines for the new cycle.
     */
    suspend fun markUnplugged(unpluggedAtMs: Long, useRoot: Boolean) = withContext(Dispatchers.IO) {
        baselineUnpluggedAtMs = unpluggedAtMs
        rootBaselineByPkg.clear()
        trafficBaselineByUid.clear()

        if (useRoot) {
            val currentRoot = parseRootBatteryStatsCheckin()
            currentRoot.forEach { (pkg, stats) ->
                rootBaselineByPkg[pkg] = stats.copy(wakelockDetails = stats.wakelockDetails.toMutableList())
                val uidRx = TrafficStats.getUidRxBytes(stats.uid).let { if (it < 0L) 0L else it }
                val uidTx = TrafficStats.getUidTxBytes(stats.uid).let { if (it < 0L) 0L else it }
                trafficBaselineByUid[stats.uid] = uidRx to uidTx
            }
        }

        // Snapshot currently running app UIDs' network traffic so stale boot totals don't leak into new cycle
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
        val start = sinceMs.coerceIn(0L, now)

        val runningPackages = runCatching {
            activityManager.runningAppProcesses
                ?.flatMap { it.pkgList?.toList().orEmpty() }
                ?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())

        val activeWakelocksByPkg = activeWakelocks.groupBy { it.packageName }
        val activeWakelocksByUid = activeWakelocks.groupBy { it.uid }

        val rawRootParsed = if (useRoot) parseRootBatteryStatsCheckin() else emptyMap()
        val rootParsed = applyUnplugBaselineIfApplicable(rawRootParsed, start)
        val usageMap = mutableMapOf<String, UsageAccumulator>()

        if (hasUsageStatsPermission() && now > start) {
            // Query exact UsageEvents strictly from `start` (last unplug time) to `now`.
            // Avoids INTERVAL_DAILY buckets that bleed usage from before the phone was unplugged.
            runCatching {
                val events = usageStatsManager.queryEvents(start, now)
                val event = UsageEvents.Event()
                val fgResumedAt = mutableMapOf<String, Long>()
                val fgsStartedAt = mutableMapOf<String, Long>()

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
                            fgResumedAt[pkg] = ts
                        }
                        UsageEvents.Event.ACTIVITY_PAUSED,
                        UsageEvents.Event.ACTIVITY_STOPPED -> {
                            val started = fgResumedAt.remove(pkg)
                            if (started != null && ts > started) {
                                acc.foregroundTimeMs += (ts - started)
                            }
                        }
                        UsageEvents.Event.FOREGROUND_SERVICE_START -> {
                            fgsStartedAt[pkg] = ts
                        }
                        UsageEvents.Event.FOREGROUND_SERVICE_STOP -> {
                            val started = fgsStartedAt.remove(pkg)
                            if (started != null && ts > started) {
                                acc.foregroundServiceTimeMs += (ts - started)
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

        for ((pkg, rootEntry) in rootParsed) {
            val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
            if (acc.foregroundTimeMs == 0L && rootEntry.fgTimeMs > 0L) {
                acc.foregroundTimeMs = rootEntry.fgTimeMs
            }
            if (acc.foregroundServiceTimeMs == 0L && rootEntry.fgsTimeMs > 0L) {
                acc.foregroundServiceTimeMs = rootEntry.fgsTimeMs
            }
            if (acc.launchCount == 0 && rootEntry.fgCount > 0) {
                acc.launchCount = rootEntry.fgCount
            }
            acc.rootEntry = rootEntry
        }

        val effectiveBatteryMah = batteryCapacityMah.coerceAtLeast(1000.0)
        val hasTrafficBaseline = baselineUnpluggedAtMs > 0L && abs(baselineUnpluggedAtMs - start) <= 60_000L

        val rawItems = usageMap.values.mapNotNull { acc ->
            val appInfo = resolveApplicationInfo(acc.packageName)
            val uid = appInfo?.uid ?: acc.rootEntry?.uid ?: return@mapNotNull null
            val appName = appInfo?.let {
                runCatching { packageManager.getApplicationLabel(it).toString() }.getOrNull()
            } ?: acc.packageName.substringAfterLast('.')
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            val rxBytes: Long
            val txBytes: Long
            if (acc.rootEntry != null) {
                rxBytes = acc.rootEntry!!.rxBytes
                txBytes = acc.rootEntry!!.txBytes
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

            val cpuUserMs = acc.rootEntry?.cpuUserMs ?: 0L
            val cpuSystemMs = acc.rootEntry?.cpuSystemMs ?: 0L
            val activeLocksForApp = activeWakelocksByPkg[acc.packageName].orEmpty() +
                activeWakelocksByUid[uid].orEmpty().filter { it.packageName != acc.packageName }

            val rootLockDetails = acc.rootEntry?.wakelockDetails.orEmpty()
            val activeConverted = activeLocksForApp.map {
                AppWakelockDetail(name = "${it.tag} (LIVE)", durationMs = it.heldDurationMs, count = 1)
            }
            val combinedLockDetails = (activeConverted + rootLockDetails)
                .distinctBy { it.name }
                .sortedByDescending { it.durationMs }
                .take(12)

            val wakelockTimeMs = maxOf(
                acc.rootEntry?.wakelockTimeMs ?: 0L,
                activeLocksForApp.sumOf { it.heldDurationMs }
            )
            val wakelockCount = maxOf(
                acc.rootEntry?.wakelockCount ?: 0,
                activeLocksForApp.size
            )
            val hasActiveWakelock = activeLocksForApp.isNotEmpty()

            val screenOnTimeMs = acc.foregroundTimeMs
            val cpuNonFgMs = ((cpuUserMs + cpuSystemMs) - screenOnTimeMs).coerceAtLeast(0L)
            val backgroundTimeMs = maxOf(
                acc.foregroundServiceTimeMs,
                wakelockTimeMs + cpuNonFgMs
            )
            val screenOffTimeMs = maxOf(wakelockTimeMs, backgroundTimeMs)
            val totalUsageTimeMs = screenOnTimeMs + backgroundTimeMs

            val estimatedMah = if (acc.rootEntry != null && acc.rootEntry!!.powerMah > 0.0) {
                acc.rootEntry!!.powerMah
            } else {
                val baseDrainMa = abs(avgDeviceCurrentMa).coerceIn(140.0, 950.0)
                val fgHours = screenOnTimeMs / 3_600_000.0
                val bgHours = backgroundTimeMs / 3_600_000.0
                val wlHours = wakelockTimeMs / 3_600_000.0
                val netMb = (rxBytes + txBytes) / (1024.0 * 1024.0)
                (fgHours * baseDrainMa * 0.72) + (bgHours * 45.0) + (wlHours * 65.0) + (netMb * 0.045)
            }

            val hasActivity = totalUsageTimeMs >= 1_000L ||
                acc.foregroundServiceTimeMs >= 1_000L ||
                (cpuUserMs + cpuSystemMs) >= 500L ||
                wakelockTimeMs >= 500L ||
                hasActiveWakelock ||
                estimatedMah >= 0.05

            if (!hasActivity) return@mapNotNull null

            val bucketLabel = resolveStandbyBucket(acc.packageName)
            val batteryCapacityPct = ((estimatedMah / effectiveBatteryMah) * 100.0)
                .toFloat().coerceIn(0f, 100f)

            AppUsageTelemetry(
                packageName = acc.packageName,
                appName = appName,
                uid = uid,
                isSystemApp = isSystem,
                totalUsageTimeMs = totalUsageTimeMs,
                screenOnTimeMs = screenOnTimeMs,
                screenOffTimeMs = screenOffTimeMs,
                foregroundTimeMs = acc.foregroundTimeMs,
                backgroundTimeMs = backgroundTimeMs,
                foregroundServiceTimeMs = acc.foregroundServiceTimeMs,
                lastTimeUsedMs = acc.lastTimeUsedMs,
                launchCount = acc.launchCount,
                cpuUserMs = cpuUserMs,
                cpuSystemMs = cpuSystemMs,
                wakelockTimeMs = wakelockTimeMs,
                wakelockCount = wakelockCount,
                wakelockDetails = combinedLockDetails,
                hasActiveWakelock = hasActiveWakelock,
                rxBytes = rxBytes,
                txBytes = txBytes,
                estimatedMah = estimatedMah,
                estimatedPercent = 0f,
                batteryCapacityPercent = batteryCapacityPct,
                standbyBucket = bucketLabel,
                isCurrentlyRunning = runningPackages.contains(acc.packageName),
                hasRootStats = acc.rootEntry != null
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
     * Subtracts the unplug baseline snapshot if Android did not automatically reset `dumpsys batterystats`
     * (e.g. after a partial charge). Automatically clears the baseline if Android DID reset batterystats.
     */
    private fun applyUnplugBaselineIfApplicable(
        current: Map<String, RootUidStats>,
        sinceMs: Long
    ): Map<String, RootUidStats> {
        if (rootBaselineByPkg.isEmpty() || baselineUnpluggedAtMs <= 0L) return current
        if (abs(baselineUnpluggedAtMs - sinceMs) > 60_000L) return current

        // Detect automatic Android batterystats reset: if total powerMah dropped sharply below baseline, clear baseline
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
                val dFg = (cur.fgTimeMs - base.fgTimeMs).coerceAtLeast(0L)
                val dFgCnt = (cur.fgCount - base.fgCount).coerceAtLeast(0)
                val dFgs = (cur.fgsTimeMs - base.fgsTimeMs).coerceAtLeast(0L)
                val dWl = (cur.wakelockTimeMs - base.wakelockTimeMs).coerceAtLeast(0L)
                val dWlCnt = (cur.wakelockCount - base.wakelockCount).coerceAtLeast(0)
                val dRx = (cur.rxBytes - base.rxBytes).coerceAtLeast(0L)
                val dTx = (cur.txBytes - base.txBytes).coerceAtLeast(0L)

                if (dMah > 0.01 || dCpuUser > 0L || dCpuSys > 0L || dFg > 0L || dFgs > 0L || dWl > 0L) {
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
                        fgTimeMs = dFg,
                        fgCount = dFgCnt,
                        fgsTimeMs = dFgs,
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
     * Parses `dumpsys batterystats --checkin` strictly for `l` (since last charge / unplug) records.
     */
    private suspend fun parseRootBatteryStatsCheckin(): Map<String, RootUidStats> {
        val res = rootShell.execSu("dumpsys batterystats --checkin", timeoutMs = 5000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyMap()

        val uidToPackage = mutableMapOf<Int, String>()
        val statsByUid = mutableMapOf<Int, RootUidStats>()

        res.stdout.lineSequence().forEach { line ->
            val cols = line.split(',')
            if (cols.size < 5) return@forEach
            val uid = cols[1].toIntOrNull() ?: return@forEach
            val category = cols[2]
            val section = cols[3]

            // UID mappings appear under 'i' (info); per-app battery metrics strictly under 'l' (since last unplugged)
            if (section == "uid") {
                val mappedUid = cols.getOrNull(4)?.toIntOrNull() ?: uid
                val pkg = cols.getOrNull(5)?.trim().orEmpty()
                if (pkg.isNotBlank() && !uidToPackage.containsKey(mappedUid)) {
                    uidToPackage[mappedUid] = pkg
                }
                return@forEach
            }

            if (category != "l") return@forEach

            when (section) {
                "pwi" -> {
                    val label = cols.getOrNull(4).orEmpty()
                    val mah = cols.getOrNull(5)?.toDoubleOrNull() ?: 0.0
                    if (label == "uid" && uid > 0 && mah > 0.0) {
                        val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                        entry.powerMah += mah
                    }
                }
                "cpu" -> {
                    val userMs = cols.getOrNull(4)?.toLongOrNull() ?: 0L
                    val sysMs = cols.getOrNull(5)?.toLongOrNull() ?: 0L
                    val fgCpuMs = cols.getOrNull(6)?.toLongOrNull() ?: 0L
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.cpuUserMs += userMs
                    entry.cpuSystemMs += sysMs
                    if (entry.fgTimeMs == 0L && fgCpuMs > 0L) entry.fgTimeMs = fgCpuMs
                }
                "fg" -> {
                    val ms = cols.getOrNull(4)?.toLongOrNull() ?: 0L
                    val cnt = cols.getOrNull(5)?.toIntOrNull() ?: 0
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.fgTimeMs += ms
                    entry.fgCount += cnt
                }
                "fgs" -> {
                    val ms = cols.getOrNull(4)?.toLongOrNull() ?: 0L
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.fgsTimeMs += ms
                }
                "wl" -> {
                    val wlName = cols.getOrNull(4)?.trim()?.removeSurrounding("\"").orEmpty().ifBlank { "partial_wakelock" }
                    val pIdx = cols.indexOf("p")
                    if (pIdx >= 0) {
                        val wlMs = cols.getOrNull(pIdx + 1)?.toLongOrNull() ?: 0L
                        val wlCnt = cols.getOrNull(pIdx + 2)?.toIntOrNull() ?: 0
                        if (wlMs > 0L || wlCnt > 0) {
                            val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                            entry.wakelockTimeMs += wlMs
                            entry.wakelockCount += wlCnt
                            entry.wakelockDetails += AppWakelockDetail(wlName, wlMs, wlCnt)
                        }
                    }
                }
                "nt" -> {
                    val mobRx = cols.getOrNull(4)?.toLongOrNull() ?: 0L
                    val mobTx = cols.getOrNull(5)?.toLongOrNull() ?: 0L
                    val wifiRx = cols.getOrNull(6)?.toLongOrNull() ?: 0L
                    val wifiTx = cols.getOrNull(7)?.toLongOrNull() ?: 0L
                    val entry = statsByUid.getOrPut(uid) { RootUidStats(uid) }
                    entry.rxBytes += (mobRx + wifiRx).coerceAtLeast(0L)
                    entry.txBytes += (mobTx + wifiTx).coerceAtLeast(0L)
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
        return byPackage
    }

    private data class UsageAccumulator(
        val packageName: String,
        var foregroundTimeMs: Long = 0L,
        var foregroundServiceTimeMs: Long = 0L,
        var lastTimeUsedMs: Long = 0L,
        var launchCount: Int = 0,
        var rootEntry: RootUidStats? = null
    )

    private data class RootUidStats(
        val uid: Int,
        var powerMah: Double = 0.0,
        var cpuUserMs: Long = 0L,
        var cpuSystemMs: Long = 0L,
        var fgTimeMs: Long = 0L,
        var fgCount: Int = 0,
        var fgsTimeMs: Long = 0L,
        var wakelockTimeMs: Long = 0L,
        var wakelockCount: Int = 0,
        val wakelockDetails: MutableList<AppWakelockDetail> = mutableListOf(),
        var rxBytes: Long = 0L,
        var txBytes: Long = 0L
    )
}
