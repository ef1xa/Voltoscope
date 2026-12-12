package com.example.telemetry

enum class RootState {
    CHECKING,
    GRANTED,
    UNAVAILABLE
}

data class RootInfo(
    val state: RootState = RootState.CHECKING,
    val suVersion: String = "",
    val uidSummary: String = "",
    val lastCheckedMs: Long = 0L,
    val errorHint: String = ""
) {
    val isGranted: Boolean get() = state == RootState.GRANTED
}

data class ActiveWakelockInfo(
    val tag: String,
    val lockType: String,
    val uid: Int,
    val packageName: String,
    val heldDurationMs: Long,
    val isKernel: Boolean
)

data class AppWakelockDetail(
    val name: String,
    val durationMs: Long,
    val count: Int
)

data class BatterySnapshot(
    val timestampMs: Long = System.currentTimeMillis(),
    val levelPercent: Int = 0,
    val isCharging: Boolean = false,
    val statusLabel: String = "Unknown",
    val pluggedSource: String = "Battery",
    val currentMa: Double = 0.0,
    val averageCurrentMa: Double = 0.0,
    val voltageMv: Int = 0,
    val powerWatts: Double = 0.0,
    val temperatureC: Double = 0.0,
    val chargeCounterMah: Double = 0.0,
    val designCapacityMah: Int? = null,
    val fullChargeCapacityMah: Int? = null,
    val healthPercent: Int? = null,
    val cycleCount: Int? = null,
    val healthLabel: String = "Good",
    val technology: String = "Li-ion",
    val chargeTimeRemainingMs: Long? = null,
    val estimatedDrainRemainingMs: Long? = null,
    val isScreenOn: Boolean = true,
    val isPowerSaveMode: Boolean = false,
    val thermalStatusLabel: String = "Nominal",
    // Device Time & Sleep Breakdown
    val totalTimeMs: Long = 0L,
    val screenOnTimeMs: Long = 0L,
    val screenOffTimeMs: Long = 0L,
    val deepSleepMs: Long = 0L,
    val awakeTimeMs: Long = 0L,
    val awakeScreenOffMs: Long = 0L,
    val deepSleepPercent: Float = 0f,
    val timeStatsSource: String = "SystemClock",
    // Per-State Drain Rates & Consumption Breakdown
    val activeRatePercentPerHr: Double = 0.0,
    val idleRatePercentPerHr: Double = 0.0,
    val screenOnUsedPercent: Double = 0.0,
    val screenOnUsedMah: Double = 0.0,
    val screenOffUsedPercent: Double = 0.0,
    val screenOffUsedMah: Double = 0.0,
    val deepSleepUsedPercent: Double = 0.0,
    val deepSleepUsedMah: Double = 0.0,
    val awakeScreenOffUsedPercent: Double = 0.0,
    val awakeScreenOffUsedMah: Double = 0.0,
    // Active Charging / Discharging Session Telemetry
    val sessionElapsedMs: Long = 0L,
    val sessionLevelDelta: Int = 0,
    val sessionMahDelta: Double = 0.0,
    val sessionRatePercentPerHr: Double = 0.0,
    val sessionPeakWatts: Double = 0.0,
    val sessionPeakAmps: Double = 0.0,
    // System I/O & Memory
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val netRxKbps: Double = 0.0,
    val netTxKbps: Double = 0.0,
    val totalMobileBytes: Long = 0L,
    val totalWifiBytes: Long = 0L,
    val fromRootSysfs: Boolean = false
) {
    val volts: Double get() = voltageMv / 1000.0
    val amps: Double get() = currentMa / 1000.0
    val averageAmps: Double get() = averageCurrentMa / 1000.0
}

data class SysfsNode(
    val path: String,
    val key: String,
    val rawValue: String,
    val formattedValue: String,
    val category: String
)

data class KernelWakeupSource(
    val name: String,
    val activeCount: Long,
    val eventCount: Long,
    val wakeupCount: Long,
    val activeTimeMs: Long,
    val totalTimeMs: Long,
    val maxTimeMs: Long,
    val isActive: Boolean
)

data class CpuCoreInfo(
    val coreIndex: Int,
    val online: Boolean,
    val curFreqMhz: Int,
    val minFreqMhz: Int,
    val maxFreqMhz: Int,
    val governor: String
) {
    val utilizationRatio: Float
        get() = if (!online || maxFreqMhz <= 0) 0f
        else (curFreqMhz.toFloat() / maxFreqMhz.toFloat()).coerceIn(0f, 1f)
}

data class ThermalZoneInfo(
    val zone: String,
    val type: String,
    val tempC: Double
)

data class AlarmWakeupStat(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val wakeupCount: Int,
    val totalRunningMs: Long,
    val topActions: List<String> = emptyList()
)

enum class AlertType(val label: String) {
    THERMAL("Thermal Limit"),
    HIGH_DRAIN("High Drain"),
    CHARGE_TARGET("Charge Target"),
    FULL_CHARGE("Full Charge"),
    LOW_BATTERY("Low Battery"),
    CHARGER_UNPLUGGED("Charger Unplugged")
}

data class TelemetryAlertEvent(
    val id: Long = System.currentTimeMillis(),
    val type: AlertType,
    val title: String,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isCritical: Boolean = false
)

enum class SessionFilterMode(val label: String) {
    ALL("All"),
    CHARGING("Charging"),
    DISCHARGING("Discharging")
}

data class ChargingControlState(
    val isSupported: Boolean = false,
    val activeNodePath: String = "",
    val activeNodeLabel: String = "",
    val isBypassNode: Boolean = false,
    val isChargingPaused: Boolean = false,
    val pauseReason: String = "",
    val lastUpdatedMs: Long = 0L
)

data class ChargerProtocolInfo(
    val protocolName: String = "Not Connected",
    val usbTypeRaw: String = "",
    val isFastCharging: Boolean = false,
    val negotiatedMaxVoltageMv: Int = 0,
    val negotiatedMaxCurrentMa: Int = 0,
    val negotiatedMaxWatts: Double = 0.0,
    val inputVoltageMv: Int = 0,
    val inputCurrentMa: Int = 0,
    val chargeTypeLabel: String = ""
)

data class AwakeBlameItem(
    val id: String,
    val packageName: String?,
    val title: String,
    val category: String, // "App" or "Kernel"
    val detail: String,
    val durationMs: Long,
    val wakeupCount: Int,
    val isActiveNow: Boolean,
    val canControlViaRoot: Boolean
)

data class CycleDrainSummary(
    val dischargeCycleCount: Int = 0,
    val chargeCycleCount: Int = 0,
    val avgActiveDrainPercentPerHr: Double = 0.0,
    val avgIdleDrainPercentPerHr: Double = 0.0,
    val avgDeepSleepRatioPercent: Double = 0.0,
    val avgChargeRatePercentPerHr: Double = 0.0,
    val avgPeakChargeWatts: Double = 0.0,
    val totalScreenOnMs: Long = 0L,
    val totalScreenOffMs: Long = 0L,
    val statusLabel: String = "Collecting cycles"
)

data class KernelSnapshot(
    val sysfsNodes: List<SysfsNode> = emptyList(),
    val wakeupSources: List<KernelWakeupSource> = emptyList(),
    val activeUserspaceWakelocks: List<ActiveWakelockInfo> = emptyList(),
    val alarmWakeups: List<AlarmWakeupStat> = emptyList(),
    val cpuCores: List<CpuCoreInfo> = emptyList(),
    val thermalZones: List<ThermalZoneInfo> = emptyList(),
    val chargerProtocol: ChargerProtocolInfo = ChargerProtocolInfo(),
    val avgCpuMhz: Int = 0,
    val activeKernelWakelockCount: Int = 0,
    val activeUserspaceWakelockCount: Int = 0,
    val totalAlarmWakeups: Int = 0,
    val rootScreenOnMs: Long? = null,
    val rootBatteryRealtimeMs: Long? = null,
    val rootBatteryUptimeMs: Long? = null,
    val rootScreenOffRealtimeMs: Long? = null,
    val rootScreenOffUptimeMs: Long? = null,
    val rootScreenOnDischargeMah: Double? = null,
    val rootScreenOffDischargeMah: Double? = null,
    val capturedAtMs: Long = 0L,
    val rootUsed: Boolean = false
) {
    val activeWakelockCount: Int get() = activeKernelWakelockCount + activeUserspaceWakelockCount
}

data class AppUsageTelemetry(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val isSystemApp: Boolean,
    val totalUsageTimeMs: Long,
    val screenOnTimeMs: Long,
    val screenOffTimeMs: Long,
    val foregroundTimeMs: Long,
    val backgroundTimeMs: Long,
    val foregroundServiceTimeMs: Long,
    val lastTimeUsedMs: Long,
    val launchCount: Int,
    val cpuUserMs: Long,
    val cpuSystemMs: Long,
    val bgCpuMs: Long = 0L,
    val jobTimeMs: Long = 0L,
    val jobCount: Int = 0,
    val syncTimeMs: Long = 0L,
    val syncCount: Int = 0,
    val wakelockTimeMs: Long,
    val wakelockCount: Int,
    val wakelockDetails: List<AppWakelockDetail> = emptyList(),
    val hasActiveWakelock: Boolean = false,
    val rxBytes: Long,
    val txBytes: Long,
    val bgNetworkBytes: Long = 0L,
    val estimatedMah: Double,
    val backgroundEstimatedMah: Double = 0.0,
    val estimatedPercent: Float,
    val batteryCapacityPercent: Float,
    val standbyBucket: String,
    val isCurrentlyRunning: Boolean,
    val hasRootStats: Boolean,
    val backgroundDataSource: String = "System"
) {
    val totalActiveMs: Long get() = totalUsageTimeMs
    val totalCpuMs: Long get() = cpuUserMs + cpuSystemMs
    val totalNetworkBytes: Long get() = rxBytes + txBytes
    val foregroundEstimatedMah: Double get() = (estimatedMah - backgroundEstimatedMah).coerceAtLeast(0.0)
}

enum class TelemetryTimeframe(val label: String, val durationMs: Long) {
    LIVE_1M("1M", 60_000L),
    MIN_15("15M", 15 * 60_000L),
    HOUR_1("1H", 60 * 60_000L),
    HOUR_24("24H", 24 * 60 * 60_000L)
}

enum class AppFilterMode(val label: String) {
    ALL("All"),
    FOREGROUND("Screen On"),
    BACKGROUND("Background"),
    WAKELOCKS("Wakelocks")
}

enum class AppSortMode(val label: String) {
    POWER("mAh / %"),
    FOREGROUND("Screen On"),
    BACKGROUND("Background"),
    WAKELOCKS("Wakelocks"),
    NETWORK("Network")
}
