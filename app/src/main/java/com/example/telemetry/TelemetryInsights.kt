package com.example.telemetry

import com.example.data.BatterySessionEntity
import com.example.ui.components.FormatUtils
import java.util.Locale
import kotlin.math.abs

/**
 * Pure analytics helpers for:
 *  1. Deep Sleep & Awake Blame Breakdown (ranking apps, wakelocks, alarms, and kernel sources)
 *  2. 7-Cycle Charging & Screen-Off Drain Summary (spotting ROM/app idle drain regressions)
 */
object TelemetryInsights {

    private val coreProtectedPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.providers.settings"
    )

    fun computeAwakeBlame(
        ownPackageName: String,
        apps: List<AppUsageTelemetry>,
        kernel: KernelSnapshot,
        maxItems: Int = 8
    ): List<AwakeBlameItem> {
        val candidates = mutableMapOf<String, AwakeBlameItem>()

        fun canRootControl(pkg: String?): Boolean {
            if (pkg.isNullOrBlank()) return false
            if (pkg == ownPackageName) return false
            if (pkg in coreProtectedPackages) return false
            return true
        }

        // 1. Active userspace wakelocks right now (highest priority)
        kernel.activeUserspaceWakelocks.groupBy { it.packageName }.forEach { (pkg, locks) ->
            val heldMs = locks.sumOf { it.heldDurationMs }
            val matchedApp = apps.firstOrNull { it.packageName == pkg }
            val label = matchedApp?.appName ?: pkg.substringAfterLast('.')
            val topTag = locks.maxByOrNull { it.heldDurationMs }?.tag.orEmpty()
            candidates["app:$pkg"] = AwakeBlameItem(
                id = "app:$pkg",
                packageName = pkg,
                title = label,
                category = "App",
                detail = "Active lock: ${topTag.ifBlank { "WakeLock" }} (${locks.size})",
                durationMs = heldMs.coerceAtLeast(matchedApp?.wakelockTimeMs ?: 0L),
                wakeupCount = matchedApp?.wakelockCount ?: locks.size,
                isActiveNow = true,
                canControlViaRoot = canRootControl(pkg)
            )
        }

        // 2. Per-app wakelock & screen-off awake contributors since last unplug
        apps.filter { it.wakelockTimeMs >= 15_000L || it.screenOffTimeMs >= 60_000L || it.hasActiveWakelock }
            .forEach { app ->
                val key = "app:${app.packageName}"
                val existing = candidates[key]
                val effectiveMs = maxOf(app.wakelockTimeMs, app.screenOffTimeMs / 2L)
                val detail = when {
                    app.wakelockTimeMs > 0L && app.wakelockDetails.isNotEmpty() ->
                        "Wakelock ${app.wakelockDetails.first().name} • ${app.wakelockCount} wakes"
                    app.wakelockTimeMs > 0L ->
                        "Held wakelock ${FormatUtils.formatDuration(app.wakelockTimeMs)} (${app.wakelockCount}x)"
                    else ->
                        "Screen-off activity ${FormatUtils.formatDuration(app.screenOffTimeMs)}"
                }
                if (existing == null) {
                    candidates[key] = AwakeBlameItem(
                        id = key,
                        packageName = app.packageName,
                        title = app.appName,
                        category = "App",
                        detail = detail,
                        durationMs = effectiveMs,
                        wakeupCount = app.wakelockCount,
                        isActiveNow = app.hasActiveWakelock,
                        canControlViaRoot = canRootControl(app.packageName)
                    )
                } else {
                    candidates[key] = existing.copy(
                        durationMs = maxOf(existing.durationMs, effectiveMs),
                        wakeupCount = maxOf(existing.wakeupCount, app.wakelockCount)
                    )
                }
            }

        // 3. Alarm wakeups from dumpsys alarm
        kernel.alarmWakeups.filter { it.wakeupCount >= 3 }.forEach { alarm ->
            val key = "app:${alarm.packageName}"
            val existing = candidates[key]
            val alarmScoreMs = alarm.totalRunningMs + alarm.wakeupCount * 2_500L
            val topAct = alarm.topActions.firstOrNull()?.substringBefore(" (").orEmpty()
            if (existing == null) {
                candidates[key] = AwakeBlameItem(
                    id = key,
                    packageName = alarm.packageName,
                    title = alarm.appName,
                    category = "App",
                    detail = "${alarm.wakeupCount} alarm wakes" + if (topAct.isNotBlank()) " · $topAct" else "",
                    durationMs = alarmScoreMs,
                    wakeupCount = alarm.wakeupCount,
                    isActiveNow = false,
                    canControlViaRoot = canRootControl(alarm.packageName)
                )
            } else {
                candidates[key] = existing.copy(
                    durationMs = existing.durationMs + alarmScoreMs,
                    wakeupCount = existing.wakeupCount + alarm.wakeupCount,
                    detail = if (existing.isActiveNow) existing.detail
                    else "${existing.detail} · ${alarm.wakeupCount} alarms"
                )
            }
        }

        // 4. Top hardware/kernel wakeup sources
        kernel.wakeupSources
            .filter { it.isActive || it.totalTimeMs >= 30_000L }
            .take(4)
            .forEach { src ->
                val key = "kernel:${src.name}"
                candidates[key] = AwakeBlameItem(
                    id = key,
                    packageName = null,
                    title = src.name,
                    category = "Kernel",
                    detail = "${src.wakeupCount} kernel wakeups · ${src.eventCount} events",
                    durationMs = src.totalTimeMs,
                    wakeupCount = src.wakeupCount.toInt().coerceAtLeast(0),
                    isActiveNow = src.isActive,
                    canControlViaRoot = false
                )
            }

        return candidates.values
            .sortedWith(
                compareByDescending<AwakeBlameItem> { it.isActiveNow }
                    .thenByDescending { it.durationMs + it.wakeupCount * 3_000L }
            )
            .take(maxItems)
    }

    fun computeSevenCycleSummary(sessions: List<BatterySessionEntity>): CycleDrainSummary {
        // Consider meaningful sessions (>= 3 minutes)
        val dischargeCycles = sessions
            .filter { !it.isCharging && it.durationMs >= 180_000L }
            .take(7)
        val chargeCycles = sessions
            .filter { it.isCharging && it.durationMs >= 180_000L }
            .take(7)

        if (dischargeCycles.isEmpty() && chargeCycles.isEmpty()) {
            return CycleDrainSummary(statusLabel = "Collecting cycles")
        }

        val totalScreenOnMs = dischargeCycles.sumOf { it.screenOnMs }
        val totalScreenOffMs = dischargeCycles.sumOf { it.screenOffMs }
        val totalDeepSleepMs = dischargeCycles.sumOf { it.deepSleepMs }

        val deepSleepRatioPct = if (totalScreenOffMs > 0L) {
            (totalDeepSleepMs.toDouble() / totalScreenOffMs.toDouble() * 100.0).coerceIn(0.0, 100.0)
        } else 0.0

        // Estimate weighted active (screen-on) and idle (screen-off) drain rates across last 7 discharge sessions
        var weightedActiveNum = 0.0
        var weightedActiveDen = 0.0
        var weightedIdleNum = 0.0
        var weightedIdleDen = 0.0

        dischargeCycles.forEach { s ->
            val durHrs = (s.durationMs / 3_600_000.0).coerceAtLeast(0.05)
            val pctUsed = abs(s.levelDelta).toDouble()
            val overallRate = if (s.ratePercentPerHr > 0.0) s.ratePercentPerHr else pctUsed / durHrs
            val onFrac = (s.screenOnMs.toDouble() / s.durationMs.toDouble()).coerceIn(0.0, 1.0)
            val offFrac = (1.0 - onFrac).coerceIn(0.0, 1.0)
            if (onFrac >= 0.35) {
                weightedActiveNum += overallRate * onFrac
                weightedActiveDen += onFrac
            }
            if (offFrac >= 0.35) {
                // Separate screen-off share from screen-on share (~5.5x screen-on draw multiplier)
                val estOffRate = (overallRate / (1.0 + onFrac * 4.5)).coerceIn(0.1, overallRate)
                weightedIdleNum += estOffRate * offFrac
                weightedIdleDen += offFrac
            }
        }

        val avgActiveRate = if (weightedActiveDen > 0.0) {
            (weightedActiveNum / weightedActiveDen).coerceIn(0.0, 40.0)
        } else if (dischargeCycles.isNotEmpty()) {
            dischargeCycles.map { it.ratePercentPerHr }.average().coerceIn(0.0, 40.0)
        } else 0.0

        val avgIdleRate = if (weightedIdleDen > 0.0) {
            (weightedIdleNum / weightedIdleDen).coerceIn(0.0, 15.0)
        } else 0.0

        val avgChargeRate = if (chargeCycles.isNotEmpty()) {
            chargeCycles.map { it.ratePercentPerHr }.average().coerceIn(0.0, 250.0)
        } else 0.0

        val avgPeakChargeW = if (chargeCycles.isNotEmpty()) {
            chargeCycles.map { it.peakPowerWatts }.average().coerceAtLeast(0.0)
        } else 0.0

        val statusLabel = when {
            dischargeCycles.isEmpty() -> "Collecting discharge cycles"
            avgIdleRate > 2.5 || (totalScreenOffMs > 600_000L && deepSleepRatioPct < 65.0) ->
                "High idle drain"
            avgIdleRate > 1.3 || (totalScreenOffMs > 600_000L && deepSleepRatioPct < 80.0) ->
                "Moderate idle"
            else -> "Optimal sleep"
        }

        return CycleDrainSummary(
            dischargeCycleCount = dischargeCycles.size,
            chargeCycleCount = chargeCycles.size,
            avgActiveDrainPercentPerHr = avgActiveRate,
            avgIdleDrainPercentPerHr = avgIdleRate,
            avgDeepSleepRatioPercent = deepSleepRatioPct,
            avgChargeRatePercentPerHr = avgChargeRate,
            avgPeakChargeWatts = avgPeakChargeW,
            totalScreenOnMs = totalScreenOnMs,
            totalScreenOffMs = totalScreenOffMs,
            statusLabel = statusLabel
        )
    }

    fun rateChargerSpeed(liveWatts: Double, maxNegotiatedWatts: Double): String {
        val peak = maxOf(liveWatts, maxNegotiatedWatts)
        return when {
            peak >= 40.0 -> "Ultra Fast"
            peak >= 22.0 -> "Super Fast"
            peak >= 14.0 -> "Fast Charge"
            peak >= 7.5 -> "Standard"
            peak > 0.5 -> "Slow / Weak Cable"
            else -> "Idle / Paused"
        }
    }

    fun formatNegotiatedSpec(info: ChargerProtocolInfo): String {
        return if (info.negotiatedMaxVoltageMv > 0 && info.negotiatedMaxCurrentMa > 0) {
            String.format(
                Locale.US,
                "%.1f V × %.2f A (%.1f W max)",
                info.negotiatedMaxVoltageMv / 1000.0,
                info.negotiatedMaxCurrentMa / 1000.0,
                info.negotiatedMaxWatts
            )
        } else if (info.inputVoltageMv > 0 && info.inputCurrentMa > 0) {
            String.format(
                Locale.US,
                "In %.2f V × %.2f A",
                info.inputVoltageMv / 1000.0,
                info.inputCurrentMa / 1000.0
            )
        } else {
            "Negotiated limit not exposed by kernel"
        }
    }
}
