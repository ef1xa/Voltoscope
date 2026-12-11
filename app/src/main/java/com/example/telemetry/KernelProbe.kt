package com.example.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Inspects low-level kernel and power telemetry:
 *  - /sys/class/power_supply/battery (and bms, usb, ac) nodes
 *  - /sys/kernel/debug/wakeup_sources and /d/wakeup_sources (root kernel wakelocks)
 *  - `dumpsys power` active userspace Wake Locks (real-time wakelock detector)
 *  - `dumpsys batterystats --checkin` global Screen On / Realtime / Uptime counters
 *  - /sys/devices/system/cpu/cpuN/cpufreq scaling frequencies and governors
 *  - /sys/class/thermal/thermal_zoneN temperatures
 */
class KernelProbe(
    private val context: Context,
    private val rootShell: RootShellExecutor
) {
    private val packageManager = context.packageManager
    private var lastLoggedKernelSummary: String? = null
    private var lastLoggedKernelAtMs: Long = 0L

    suspend fun sampleKernel(useRoot: Boolean): KernelSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val sysfsNodes = readSysfsNodes(useRoot)
        val wakeupSources = if (useRoot) readWakeupSourcesRoot() else emptyList()
        val activeUserspaceWakelocks = if (useRoot) readActiveUserspaceWakelocksRoot() else emptyList()
        val alarmWakeups = if (useRoot) readAlarmWakeupsRoot() else emptyList()
        val rootTimes = if (useRoot) readRootBatteryTimeStats() else null
        val cpuCores = readCpuCores(useRoot)
        val thermalZones = readThermalZones(useRoot)

        val onlineCores = cpuCores.filter { it.online && it.curFreqMhz > 0 }
        val avgCpuMhz = if (onlineCores.isNotEmpty()) {
            onlineCores.map { it.curFreqMhz }.average().toInt()
        } else 0
        val activeKernelCount = wakeupSources.count { it.isActive }

        val summary = "Sampled (root=$useRoot): ${sysfsNodes.size} sysfs, ${thermalZones.size} thermal, " +
            "${cpuCores.size} CPU cores, ${activeUserspaceWakelocks.size} active locks, ${alarmWakeups.size} alarm apps"
        if (summary != lastLoggedKernelSummary || now - lastLoggedKernelAtMs >= 60_000L) {
            lastLoggedKernelSummary = summary
            lastLoggedKernelAtMs = now
            AppLogger.telemetry("Kernel", summary)
        }

        KernelSnapshot(
            sysfsNodes = sysfsNodes,
            wakeupSources = wakeupSources,
            activeUserspaceWakelocks = activeUserspaceWakelocks,
            alarmWakeups = alarmWakeups,
            cpuCores = cpuCores,
            thermalZones = thermalZones,
            avgCpuMhz = avgCpuMhz,
            activeKernelWakelockCount = activeKernelCount,
            activeUserspaceWakelockCount = activeUserspaceWakelocks.size,
            totalAlarmWakeups = alarmWakeups.sumOf { it.wakeupCount },
            rootScreenOnMs = rootTimes?.screenOnMs,
            rootBatteryRealtimeMs = rootTimes?.batteryRealtimeMs,
            rootBatteryUptimeMs = rootTimes?.batteryUptimeMs,
            rootScreenOffRealtimeMs = rootTimes?.screenOffRealtimeMs,
            rootScreenOffUptimeMs = rootTimes?.screenOffUptimeMs,
            rootScreenOnDischargeMah = rootTimes?.screenOnDischargeMah,
            rootScreenOffDischargeMah = rootTimes?.screenOffDischargeMah,
            capturedAtMs = now,
            rootUsed = useRoot
        )
    }

    suspend fun readBatteryTimeStatsOnly(): RootBatteryTimes? = withContext(Dispatchers.IO) {
        readRootBatteryTimeStats()
    }

    suspend fun resetBatteryStatsRoot(): Boolean {
        val res = rootShell.execSu("dumpsys batterystats --reset", timeoutMs = 4000L)
        return res.isSuccess
    }

    /**
     * Parses `su -c "dumpsys alarm"` Alarm Stats section to detect apps waking the device
     * from deep sleep via RTC_WAKEUP / ELAPSED_REALTIME_WAKEUP alarms.
     */
    private suspend fun readAlarmWakeupsRoot(): List<AlarmWakeupStat> {
        val res = rootShell.execSu("dumpsys alarm", timeoutMs = 4000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyList()

        val results = mutableListOf<AlarmWakeupStat>()
        var inAlarmStats = false
        // Matches lines like: "  u0a215:com.whatsapp +12s345ms running, 42 wakeups:"
        // or "  1000:android +2m10s running, 120 wakeups:"
        val pkgHeaderRegex = Regex("""^\s{2,4}(?:u\d+a(\d+)|(\d+)):([^\s]+)\s+\+([0-9dhms]+)\s+running,\s+(\d+)\s+wakeups:""")
        // Matches detail lines like: "    +4s120ms 18 wakes 18 alarms, last -2m14s: *walarm*:com.pkg.ACTION"
        val actionLineRegex = Regex("""^\s{4,8}\+[0-9dhms]+\s+(\d+)\s+wakes\s+\d+\s+alarms.*:\s*(.+)$""")

        var currentPkg: String? = null
        var currentUid = -1
        var currentWakeups = 0
        var currentRunningMs = 0L
        var currentActions = mutableListOf<Pair<Int, String>>()

        fun flushCurrent() {
            val pkg = currentPkg ?: return
            if (currentWakeups > 0 || currentRunningMs > 0L) {
                val appName = resolveAppLabel(pkg)
                val topActs = currentActions
                    .sortedByDescending { it.first }
                    .take(3)
                    .map { (wakes, name) -> "${name.removePrefix("*walarm*:").removePrefix("*alarm*:").trim()} ($wakes)" }
                results += AlarmWakeupStat(
                    packageName = pkg,
                    appName = appName,
                    uid = currentUid,
                    wakeupCount = currentWakeups,
                    totalRunningMs = currentRunningMs,
                    topActions = topActs
                )
            }
            currentPkg = null
            currentActions = mutableListOf()
        }

        res.stdout.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed == "Alarm Stats:") {
                inAlarmStats = true
                return@forEach
            }
            if (!inAlarmStats) return@forEach

            val pkgMatch = pkgHeaderRegex.find(line)
            if (pkgMatch != null) {
                flushCurrent()
                val appId = pkgMatch.groupValues[1].toIntOrNull()
                val rawUid = pkgMatch.groupValues[2].toIntOrNull()
                currentUid = rawUid ?: (if (appId != null) 10000 + appId else -1)
                currentPkg = pkgMatch.groupValues[3]
                currentRunningMs = parseAndroidCompactDuration(pkgMatch.groupValues[4])
                currentWakeups = pkgMatch.groupValues[5].toIntOrNull() ?: 0
                return@forEach
            }

            if (currentPkg != null) {
                val actMatch = actionLineRegex.find(line)
                if (actMatch != null) {
                    val wakes = actMatch.groupValues[1].toIntOrNull() ?: 0
                    val actionTag = actMatch.groupValues[2].trim()
                    if (wakes > 0 && actionTag.isNotBlank()) {
                        currentActions += wakes to actionTag
                    }
                }
            }
        }
        flushCurrent()

        return results
            .sortedWith(compareByDescending<AlarmWakeupStat> { it.wakeupCount }.thenByDescending { it.totalRunningMs })
            .take(30)
    }

    private fun resolveAppLabel(packageName: String): String = runCatching {
        val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            packageManager.getApplicationInfo(packageName, android.content.pm.PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(packageName, 0)
        }
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName.substringAfterLast('.'))

    /**
     * Parses `su -c "dumpsys power"` Wake Locks section to detect every currently held
     * Android wakelock (lock type, tag name, held duration, UID, and package name).
     */
    private suspend fun readActiveUserspaceWakelocksRoot(): List<ActiveWakelockInfo> {
        val res = rootShell.execSu("dumpsys power", timeoutMs = 3000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyList()

        val locks = mutableListOf<ActiveWakelockInfo>()
        var inWakeLocksBlock = false
        val lockLineRegex = Regex(
            """^\s*([A-Z0-9_]+)\s+'([^']+)'(.*)uid=(\d+)"""
        )
        val acqRegex = Regex("""ACQ=-([0-9dhms]+)""")

        res.stdout.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("Wake Locks: size=")) {
                inWakeLocksBlock = true
                return@forEach
            }
            if (inWakeLocksBlock) {
                if (trimmed.isEmpty() || (!line.startsWith("  ") && !trimmed.contains("WAKE_LOCK"))) {
                    if (locks.isNotEmpty() || trimmed.startsWith("Suspend Blockers")) {
                        inWakeLocksBlock = false
                        return@forEach
                    }
                }
                val match = lockLineRegex.find(line)
                if (match != null) {
                    val lockType = match.groupValues[1]
                    val tag = match.groupValues[2]
                    val rest = match.groupValues[3]
                    val uid = match.groupValues[4].toIntOrNull() ?: -1
                    val acqStr = acqRegex.find(rest)?.groupValues?.getOrNull(1).orEmpty()
                    val heldMs = parseAndroidCompactDuration(acqStr)
                    val pkg = if (uid >= 0) {
                        runCatching { packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
                            ?: if (uid == 1000) "android.system" else "uid:$uid"
                    } else "system"

                    locks += ActiveWakelockInfo(
                        tag = tag,
                        lockType = lockType,
                        uid = uid,
                        packageName = pkg,
                        heldDurationMs = heldMs,
                        isKernel = false
                    )
                }
            }
        }
        return locks.sortedByDescending { it.heldDurationMs }
    }

    private fun parseAndroidCompactDuration(text: String): Long {
        if (text.isBlank()) return 0L
        var total = 0L
        val tokenRegex = Regex("""(\d+)(ms|d|h|m|s)""")
        tokenRegex.findAll(text).forEach { m ->
            val value = m.groupValues[1].toLongOrNull() ?: 0L
            total += when (m.groupValues[2]) {
                "d" -> value * 86_400_000L
                "h" -> value * 3_600_000L
                "m" -> value * 60_000L
                "s" -> value * 1_000L
                "ms" -> value
                else -> 0L
            }
        }
        return total
    }

    data class RootBatteryTimes(
        val batteryRealtimeMs: Long?,
        val batteryUptimeMs: Long?,
        val screenOnMs: Long?,
        val screenOffRealtimeMs: Long? = null,
        val screenOffUptimeMs: Long? = null,
        val screenOnDischargeMah: Double? = null,
        val screenOffDischargeMah: Double? = null
    )

    /**
     * Parses `dumpsys batterystats` "Statistics since last charge:" block for exact since-unplugged
     * Screen On, Screen Off, Deep Sleep, Awake, and per-state mAh discharge counters across Android 11-17.
     * Falls back to strict global-since-last-charge (`0,l`) `--checkin` lines if needed.
     */
    private suspend fun readRootBatteryTimeStats(): RootBatteryTimes? {
        val primaryRes = rootShell.execSu(
            "dumpsys batterystats 2>/dev/null | sed -n '/Statistics since last charge:/,\$p' | head -n 95; true",
            timeoutMs = 3500L
        )

        var batteryRealtimeMs: Long? = null
        var batteryUptimeMs: Long? = null
        var screenOffRealtimeMs: Long? = null
        var screenOffUptimeMs: Long? = null
        var screenOnMs: Long? = null
        var screenOnDischargeMah: Double? = null
        var screenOffDischargeMah: Double? = null
        var screenDozeDischargeMah = 0.0

        if (primaryRes.stdout.isNotBlank()) {
            val timeOnBatteryRegex = Regex(
                """^Time on battery:\s+([0-9dhms ]+?)\s*\([^)]*\)\s*realtime,\s*([0-9dhms ]+?)\s*\([^)]*\)\s*uptime"""
            )
            val timeScreenOffRegex = Regex(
                """^Time on battery screen off:\s+([0-9dhms ]+?)\s*\([^)]*\)\s*realtime,\s*([0-9dhms ]+?)\s*\([^)]*\)\s*uptime"""
            )
            val screenOnRegex = Regex("""^Screen on:\s+([0-9dhms ]+?)\s*\(""")
            val screenOnMahRegex = Regex("""^Screen on discharge:\s+([0-9.]+)\s*mAh""")
            val screenOffMahRegex = Regex("""^Screen off discharge:\s+([0-9.]+)\s*mAh""")
            val screenDozeMahRegex = Regex("""^Screen doze discharge:\s+([0-9.]+)\s*mAh""")

            primaryRes.stdout.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach

                timeOnBatteryRegex.find(line)?.let { m ->
                    batteryRealtimeMs = parseAndroidCompactDuration(m.groupValues[1])
                    batteryUptimeMs = parseAndroidCompactDuration(m.groupValues[2])
                    return@forEach
                }
                timeScreenOffRegex.find(line)?.let { m ->
                    screenOffRealtimeMs = parseAndroidCompactDuration(m.groupValues[1])
                    screenOffUptimeMs = parseAndroidCompactDuration(m.groupValues[2])
                    return@forEach
                }
                screenOnRegex.find(line)?.let { m ->
                    screenOnMs = parseAndroidCompactDuration(m.groupValues[1])
                    return@forEach
                }
                screenOnMahRegex.find(line)?.let { m ->
                    screenOnDischargeMah = m.groupValues[1].toDoubleOrNull()
                    return@forEach
                }
                screenOffMahRegex.find(line)?.let { m ->
                    screenOffDischargeMah = m.groupValues[1].toDoubleOrNull()
                    return@forEach
                }
                screenDozeMahRegex.find(line)?.let { m ->
                    screenDozeDischargeMah = m.groupValues[1].toDoubleOrNull() ?: 0.0
                    return@forEach
                }
            }
        }

        if (screenOffDischargeMah != null && screenDozeDischargeMah > 0.0) {
            screenOffDischargeMah = screenOffDischargeMah!! + screenDozeDischargeMah
        }

        // Strict fallback to global since-last-charge (`0,l`) --checkin fields if text parse missed them
        if (batteryRealtimeMs == null || screenOnMs == null) {
            val checkinRes = rootShell.execSu(
                "dumpsys batterystats --checkin 2>/dev/null | grep -E ',0,l,(bt|m),' | head -n 6; true",
                timeoutMs = 3000L
            )
            if (checkinRes.stdout.isNotBlank()) {
                checkinRes.stdout.lineSequence().forEach { line ->
                    val cols = line.split(',')
                    if (cols.size < 6) return@forEach
                    if (cols[1] != "0" || cols[2] != "l") return@forEach
                    when (cols[3]) {
                        "bt" -> {
                            val btRt = cols.getOrNull(5)?.toLongOrNull()
                            val btUp = cols.getOrNull(6)?.toLongOrNull()
                            if (batteryRealtimeMs == null && btRt != null && btRt >= 0L) batteryRealtimeMs = btRt
                            if (batteryUptimeMs == null && btUp != null && btUp >= 0L) batteryUptimeMs = btUp
                        }
                        "m" -> {
                            val scr = cols.getOrNull(4)?.toLongOrNull()
                            if (screenOnMs == null && scr != null && scr >= 0L) screenOnMs = scr
                        }
                    }
                }
            }
        }

        return if (batteryRealtimeMs != null || screenOnMs != null) {
            RootBatteryTimes(
                batteryRealtimeMs = batteryRealtimeMs,
                batteryUptimeMs = batteryUptimeMs,
                screenOnMs = screenOnMs,
                screenOffRealtimeMs = screenOffRealtimeMs,
                screenOffUptimeMs = screenOffUptimeMs,
                screenOnDischargeMah = screenOnDischargeMah,
                screenOffDischargeMah = screenOffDischargeMah
            )
        } else null
    }

    private suspend fun readSysfsNodes(useRoot: Boolean): List<SysfsNode> {
        val targetDirs = listOf(
            "/sys/class/power_supply/battery" to "Battery",
            "/sys/class/power_supply/bms" to "BMS",
            "/sys/class/power_supply/usb" to "USB",
            "/sys/class/power_supply/ac" to "AC"
        )
        val interestingKeys = listOf(
            "status", "health", "present", "capacity", "capacity_level",
            "current_now", "current_avg", "voltage_now", "voltage_ocv", "voltage_max_design",
            "temp", "technology", "charge_counter", "charge_full", "charge_full_design",
            "cycle_count", "charge_type", "input_current_limit", "constant_charge_current_max",
            "resistance", "resistance_id", "online", "type", "current_max", "voltage_max"
        )

        val nodes = mutableListOf<SysfsNode>()
        if (useRoot) {
            val script = """
                for entry in battery:Battery bms:BMS usb:USB ac:AC; do
                  sub=${'$'}{entry%%:*}
                  catg=${'$'}{entry##*:}
                  dir="/sys/class/power_supply/${'$'}sub"
                  if [ -d "${'$'}dir" ]; then
                    for k in ${interestingKeys.joinToString(" ")}; do
                      if [ -r "${'$'}dir/${'$'}k" ]; then
                        read -r v < "${'$'}dir/${'$'}k" 2>/dev/null || v=""
                        if [ -n "${'$'}v" ]; then
                          echo "${'$'}catg|${'$'}dir/${'$'}k|${'$'}k|${'$'}v"
                        fi
                      fi
                    done
                  fi
                done
                true
            """.trimIndent()
            val res = rootShell.execSu(script, timeoutMs = 4500L)
            if (res.stdout.isNotBlank()) {
                res.stdout.lineSequence().forEach { line ->
                    val parts = line.split("|")
                    if (parts.size >= 4) {
                        val category = parts[0]
                        val path = parts[1]
                        val key = parts[2]
                        val raw = parts[3].trim()
                        nodes += SysfsNode(
                            path = path,
                            key = key,
                            rawValue = raw,
                            formattedValue = formatSysfsValue(key, raw),
                            category = category
                        )
                    }
                }
            }
        } else {
            for ((dirPath, category) in targetDirs) {
                val dir = File(dirPath)
                if (!dir.exists() || !dir.isDirectory) continue
                for (key in interestingKeys) {
                    val raw = rootShell.readFileDirect("$dirPath/$key") ?: continue
                    if (raw.isNotBlank()) {
                        nodes += SysfsNode(
                            path = "$dirPath/$key",
                            key = key,
                            rawValue = raw,
                            formattedValue = formatSysfsValue(key, raw),
                            category = category
                        )
                    }
                }
            }
        }
        return nodes
    }

    private suspend fun readWakeupSourcesRoot(): List<KernelWakeupSource> {
        val script = """
            if [ -r /sys/kernel/debug/wakeup_sources ]; then
              cat /sys/kernel/debug/wakeup_sources
            elif [ -r /d/wakeup_sources ]; then
              cat /d/wakeup_sources
            elif [ -r /proc/wakelocks ]; then
              cat /proc/wakelocks
            fi
        """.trimIndent()
        val res = rootShell.execSu(script, timeoutMs = 3000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyList()

        val sources = mutableListOf<KernelWakeupSource>()
        res.stdout.lineSequence().drop(1).forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank()) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 8) {
                val name = parts[0]
                val activeCount = parts[1].toLongOrNull() ?: 0L
                val eventCount = parts[2].toLongOrNull() ?: 0L
                val wakeupCount = parts[3].toLongOrNull() ?: 0L
                val activeSince = parts[5].toLongOrNull() ?: 0L
                val totalTime = parts[6].toLongOrNull() ?: 0L
                val maxTime = parts[7].toLongOrNull() ?: 0L
                if (totalTime > 0L || activeSince > 0L || activeCount > 0L) {
                    sources += KernelWakeupSource(
                        name = name,
                        activeCount = activeCount,
                        eventCount = eventCount,
                        wakeupCount = wakeupCount,
                        activeTimeMs = activeSince,
                        totalTimeMs = totalTime,
                        maxTimeMs = maxTime,
                        isActive = activeSince > 0L
                    )
                }
            }
        }
        return sources
            .sortedWith(compareByDescending<KernelWakeupSource> { it.isActive }.thenByDescending { it.totalTimeMs })
            .take(35)
    }

    private suspend fun readCpuCores(useRoot: Boolean): List<CpuCoreInfo> {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
        if (useRoot) {
            val script = """
                for i in ${'$'}(seq 0 ${coreCount - 1}); do
                  base="/sys/devices/system/cpu/cpu${'$'}i"
                  on="1"
                  [ -r "${'$'}base/online" ] && read -r on < "${'$'}base/online" 2>/dev/null || true
                  cur="0"; [ -r "${'$'}base/cpufreq/scaling_cur_freq" ] && read -r cur < "${'$'}base/cpufreq/scaling_cur_freq" 2>/dev/null || true
                  min="0"; [ -r "${'$'}base/cpufreq/cpuinfo_min_freq" ] && read -r min < "${'$'}base/cpufreq/cpuinfo_min_freq" 2>/dev/null || true
                  max="0"; [ -r "${'$'}base/cpufreq/cpuinfo_max_freq" ] && read -r max < "${'$'}base/cpufreq/cpuinfo_max_freq" 2>/dev/null || true
                  gov="unknown"; [ -r "${'$'}base/cpufreq/scaling_governor" ] && read -r gov < "${'$'}base/cpufreq/scaling_governor" 2>/dev/null || true
                  echo "${'$'}i|${'$'}on|${'$'}cur|${'$'}min|${'$'}max|${'$'}gov"
                done
                true
            """.trimIndent()
            val res = rootShell.execSu(script, timeoutMs = 4000L)
            if (res.stdout.isNotBlank()) {
                return res.stdout.lineSequence().mapNotNull { line ->
                    val p = line.split("|")
                    if (p.size >= 6) {
                        CpuCoreInfo(
                            coreIndex = p[0].toIntOrNull() ?: return@mapNotNull null,
                            online = p[1].trim() != "0",
                            curFreqMhz = (p[2].trim().toLongOrNull() ?: 0L).div(1000L).toInt(),
                            minFreqMhz = (p[3].trim().toLongOrNull() ?: 0L).div(1000L).toInt(),
                            maxFreqMhz = (p[4].trim().toLongOrNull() ?: 0L).div(1000L).toInt(),
                            governor = p[5].trim().ifBlank { "unknown" }
                        )
                    } else null
                }.toList()
            }
        }

        return (0 until coreCount).map { i ->
            val base = "/sys/devices/system/cpu/cpu$i"
            val online = rootShell.readFileDirect("$base/online")?.trim() != "0"
            val curKhz = rootShell.readFileDirect("$base/cpufreq/scaling_cur_freq")?.toLongOrNull() ?: 0L
            val minKhz = rootShell.readFileDirect("$base/cpufreq/cpuinfo_min_freq")?.toLongOrNull() ?: 0L
            val maxKhz = rootShell.readFileDirect("$base/cpufreq/cpuinfo_max_freq")?.toLongOrNull() ?: 0L
            val gov = rootShell.readFileDirect("$base/cpufreq/scaling_governor") ?: "restricted"
            CpuCoreInfo(
                coreIndex = i,
                online = online,
                curFreqMhz = (curKhz / 1000L).toInt(),
                minFreqMhz = (minKhz / 1000L).toInt(),
                maxFreqMhz = (maxKhz / 1000L).toInt(),
                governor = gov
            )
        }
    }

    private suspend fun readThermalZones(useRoot: Boolean): List<ThermalZoneInfo> {
        val zones = mutableListOf<ThermalZoneInfo>()

        if (useRoot) {
            // 1. Zero-fork POSIX shell scan of /sys/class/thermal & /sys/class/hwmon
            val script = """
                for z in /sys/class/thermal/thermal_zone*; do
                  [ -r "${'$'}z/temp" ] || continue
                  v=""
                  read -r v < "${'$'}z/temp" 2>/dev/null || continue
                  [ -n "${'$'}v" ] || continue
                  name="${'$'}{z##*/}"
                  t=""
                  [ -r "${'$'}z/type" ] && read -r t < "${'$'}z/type" 2>/dev/null || true
                  echo "${'$'}name|${'$'}{t:-${'$'}name}|${'$'}v"
                done
                for h in /sys/class/hwmon/hwmon*/temp*_input; do
                  [ -r "${'$'}h" ] || continue
                  v=""
                  read -r v < "${'$'}h" 2>/dev/null || continue
                  [ -n "${'$'}v" ] || continue
                  d="${'$'}{h%/*}"
                  n=""
                  [ -r "${'$'}d/name" ] && read -r n < "${'$'}d/name" 2>/dev/null || true
                  echo "${'$'}{d##*/}_${'$'}{h##*/}|${'$'}{n:-hwmon}|${'$'}v"
                done
                true
            """.trimIndent()
            val res = rootShell.execSu(script, timeoutMs = 5000L)
            if (res.stdout.isNotBlank()) {
                res.stdout.lineSequence().forEach { line ->
                    val p = line.split("|")
                    if (p.size >= 3) {
                        val raw = p[2].trim().toDoubleOrNull() ?: return@forEach
                        val tempC = normalizeThermalTemp(raw)
                        if (tempC in 5.0..115.0) {
                            zones += ThermalZoneInfo(
                                zone = p[0].trim(),
                                type = p[1].trim().ifBlank { p[0].trim() },
                                tempC = tempC
                            )
                        }
                    }
                }
            }

            // 2. Android Thermal HAL via `dumpsys thermalservice` (works even when sysfs is SELinux-restricted)
            val halZones = readThermalServiceHalRoot()
            if (halZones.isNotEmpty()) {
                val existingTypes = zones.map { it.type.lowercase(Locale.US) }.toMutableSet()
                halZones.forEach { hz ->
                    if (existingTypes.add(hz.type.lowercase(Locale.US))) {
                        zones += hz
                    }
                }
            }
        }

        // 3. Direct non-root /sys/class/thermal fallback
        if (zones.isEmpty()) {
            val thermalRoot = File("/sys/class/thermal")
            thermalRoot.listFiles()?.filter { it.name.startsWith("thermal_zone") }?.forEach { dir ->
                val type = rootShell.readFileDirect("${dir.absolutePath}/type") ?: dir.name
                val raw = rootShell.readFileDirect("${dir.absolutePath}/temp")?.toDoubleOrNull() ?: return@forEach
                val tempC = normalizeThermalTemp(raw)
                if (tempC in 5.0..115.0) {
                    zones += ThermalZoneInfo(zone = dir.name, type = type, tempC = tempC)
                }
            }
        }

        // 4. Guaranteed battery thermistor fallback via Android BatteryManager broadcast
        if (zones.isEmpty()) {
            val batteryIntent = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val rawTempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (rawTempTenths != null && rawTempTenths != Int.MIN_VALUE) {
                val batteryTempC = rawTempTenths / 10.0
                if (batteryTempC in 5.0..115.0) {
                    zones += ThermalZoneInfo(zone = "battery", type = "Battery Thermistor", tempC = batteryTempC)
                }
            }
        }

        return zones
            .distinctBy { it.type.lowercase(Locale.US) }
            .sortedByDescending { it.tempC }
            .take(24)
    }

    /**
     * Parses `su -c "dumpsys thermalservice"` for Android HAL thermal sensors
     * (e.g. `Temperature{mValue=34.2, mType=2, mName=battery, mStatus=0}`).
     */
    private suspend fun readThermalServiceHalRoot(): List<ThermalZoneInfo> {
        val res = rootShell.execSu("dumpsys thermalservice", timeoutMs = 4000L)
        if (res.stdout.isBlank()) return emptyList()

        val tempRegex = Regex("""Temperature\{mValue=([-0-9.]+),\s*mType=(\d+),\s*mName=([^,}]+)""")
        val results = mutableListOf<ThermalZoneInfo>()
        var inHalSection = false

        res.stdout.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.contains("Current temperatures from HAL", ignoreCase = true) ||
                trimmed.contains("Cached temperatures", ignoreCase = true)
            ) {
                inHalSection = true
            }
            val match = tempRegex.find(trimmed) ?: return@forEach
            val value = match.groupValues[1].toDoubleOrNull() ?: return@forEach
            val typeId = match.groupValues[2].toIntOrNull() ?: -1
            val rawName = match.groupValues[3].trim()
            val tempC = normalizeThermalTemp(value)
            if (tempC in 5.0..115.0 && rawName.isNotBlank()) {
                val label = when {
                    rawName.length > 2 -> rawName
                    typeId == 0 -> "CPU ($rawName)"
                    typeId == 1 -> "GPU ($rawName)"
                    typeId == 2 -> "Battery ($rawName)"
                    typeId == 3 -> "Skin ($rawName)"
                    typeId == 4 -> "USB Port ($rawName)"
                    typeId == 5 -> "Power Amp ($rawName)"
                    else -> rawName
                }
                if (inHalSection || results.size < 32) {
                    results += ThermalZoneInfo(
                        zone = "hal_$rawName",
                        type = label,
                        tempC = tempC
                    )
                }
            }
        }
        return results
    }

    private fun normalizeThermalTemp(raw: Double): Double = when {
        abs(raw) > 1000.0 -> raw / 1000.0
        abs(raw) > 150.0 -> raw / 10.0
        else -> raw
    }

    private fun formatSysfsValue(key: String, raw: String): String {
        val num = raw.toLongOrNull() ?: return raw
        return when (key) {
            "current_now", "current_avg", "current_max", "input_current_limit", "constant_charge_current_max" -> {
                val ma = if (abs(num) >= 10_000L) num / 1000.0 else num.toDouble()
                String.format(Locale.US, "%.3f A (%.0f mA)", ma / 1000.0, ma)
            }
            "voltage_now", "voltage_ocv", "voltage_max_design", "voltage_max" -> {
                val mv = if (num > 100_000L) num / 1000.0 else num.toDouble()
                String.format(Locale.US, "%.3f V (%.0f mV)", mv / 1000.0, mv)
            }
            "temp" -> {
                val c = if (abs(num) > 1000L) num / 1000.0 else num / 10.0
                String.format(Locale.US, "%.1f °C", c)
            }
            "charge_counter", "charge_full", "charge_full_design" -> {
                val mah = if (num > 100_000L) num / 1000.0 else num.toDouble()
                String.format(Locale.US, "%.0f mAh", mah)
            }
            "capacity" -> "$num %"
            "cycle_count" -> "$num cycles"
            "resistance" -> String.format(Locale.US, "%.1f mΩ", num / 1000.0)
            else -> raw
        }
    }
}
