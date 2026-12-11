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
import kotlin.math.abs

/**
 * Collects real per-app battery & usage telemetry:
 *  - Total usage time, Screen On (Foreground) time, Screen Off / Background / FGS time
 *  - mAh used, % of current battery usage, and % of device battery capacity
 *  - Per-app partial wakelock tags, durations, wake counts, and active wakelock detection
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

    suspend fun collectAppTelemetry(
        windowMs: Long = 24L * 60 * 60 * 1000L,
        useRoot: Boolean,
        avgDeviceCurrentMa: Double,
        batteryCapacityMah: Double = 4500.0,
        activeWakelocks: List<ActiveWakelockInfo> = emptyList()
    ): List<AppUsageTelemetry> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val start = (now - windowMs).coerceAtLeast(0L)

        val runningPackages = runCatching {
            activityManager.runningAppProcesses
                ?.flatMap { it.pkgList?.toList().orEmpty() }
                ?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())

        val activeWakelocksByPkg = activeWakelocks.groupBy { it.packageName }
        val activeWakelocksByUid = activeWakelocks.groupBy { it.uid }

        val rootParsed = if (useRoot) parseRootBatteryStatsCheckin() else emptyMap()
        val usageMap = mutableMapOf<String, UsageAccumulator>()

        if (hasUsageStatsPermission()) {
            val statsList = runCatching {
                usageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
            }.getOrNull().orEmpty()

            for (stat in statsList) {
                val pkg = stat.packageName ?: continue
                val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                acc.foregroundTimeMs += stat.totalTimeInForeground
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    acc.foregroundServiceTimeMs += stat.totalTimeForegroundServiceUsed
                }
                if (stat.lastTimeUsed > acc.lastTimeUsedMs) {
                    acc.lastTimeUsedMs = stat.lastTimeUsed
                }
            }

            runCatching {
                val events = usageStatsManager.queryEvents(start, now)
                val event = UsageEvents.Event()
                val fgsStarts = mutableMapOf<String, Long>()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    val pkg = event.packageName ?: continue
                    val acc = usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
                    when (event.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED -> acc.launchCount++
                        UsageEvents.Event.FOREGROUND_SERVICE_START -> {
                            fgsStarts[pkg] = event.timeStamp
                        }
                        UsageEvents.Event.FOREGROUND_SERVICE_STOP -> {
                            val started = fgsStarts.remove(pkg)
                            if (started != null && event.timeStamp > started) {
                                val delta = event.timeStamp - started
                                if (acc.foregroundServiceTimeMs < delta) {
                                    acc.foregroundServiceTimeMs += delta
                                }
                            }
                        }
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

        if (usageMap.isEmpty()) {
            val launcherApps = queryLauncherPackages()
            for (pkg in (launcherApps + runningPackages + context.packageName)) {
                usageMap.getOrPut(pkg) { UsageAccumulator(pkg) }
            }
        }

        val effectiveBatteryMah = batteryCapacityMah.coerceAtLeast(1000.0)

        val rawItems = usageMap.values.mapNotNull { acc ->
            val appInfo = resolveApplicationInfo(acc.packageName)
            val uid = appInfo?.uid ?: acc.rootEntry?.uid ?: return@mapNotNull null
            val appName = appInfo?.let {
                runCatching { packageManager.getApplicationLabel(it).toString() }.getOrNull()
            } ?: acc.packageName.substringAfterLast('.')
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            val uidRx = TrafficStats.getUidRxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it.coerceAtLeast(0L) }
            val uidTx = TrafficStats.getUidTxBytes(uid).let { if (it == TrafficStats.UNSUPPORTED.toLong()) 0L else it.coerceAtLeast(0L) }
            val rxBytes = maxOf(uidRx, acc.rootEntry?.rxBytes ?: 0L)
            val txBytes = maxOf(uidTx, acc.rootEntry?.txBytes ?: 0L)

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

            val hasActivity = totalUsageTimeMs > 0L ||
                acc.foregroundServiceTimeMs > 0L ||
                (cpuUserMs + cpuSystemMs) > 0L ||
                wakelockTimeMs > 0L ||
                hasActiveWakelock ||
                (rxBytes + txBytes) > 0L ||
                (acc.rootEntry?.powerMah ?: 0.0) > 0.01 ||
                acc.packageName == context.packageName ||
                runningPackages.contains(acc.packageName)

            if (!hasActivity) return@mapNotNull null

            val bucketLabel = resolveStandbyBucket(acc.packageName)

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

    private fun queryLauncherPackages(): Set<String> {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        return runCatching {
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, 0)
            }
            resolved.mapNotNull { it.activityInfo?.packageName }.toSet()
        }.getOrDefault(emptySet())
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

    private suspend fun parseRootBatteryStatsCheckin(): Map<String, RootUidStats> {
        val res = rootShell.execSu("dumpsys batterystats --checkin", timeoutMs = 5000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyMap()

        val uidToPackage = mutableMapOf<Int, String>()
        val statsByUid = mutableMapOf<Int, RootUidStats>()

        res.stdout.lineSequence().forEach { line ->
            val cols = line.split(',')
            if (cols.size < 5) return@forEach
            val uid = cols[1].toIntOrNull() ?: return@forEach
            val section = cols[3]

            when (section) {
                "uid" -> {
                    val mappedUid = cols.getOrNull(4)?.toIntOrNull() ?: uid
                    val pkg = cols.getOrNull(5)?.trim().orEmpty()
                    if (pkg.isNotBlank() && !uidToPackage.containsKey(mappedUid)) {
                        uidToPackage[mappedUid] = pkg
                    }
                }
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
