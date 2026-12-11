package com.example.telemetry

import android.os.Build
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import kotlin.math.abs
import kotlin.math.sin

/**
 * Generates a physically consistent 10% battery discharge simulation (88% -> 78%, ~465 mAh on a
 * 4,650 mAh Li-ion cell over 1h 42m) for previewing all telemetry screens, charts, wakelocks,
 * alarm wakeups, and session history on an Android Emulator.
 */
object TelemetrySimulator {

    fun isLikelyEmulator(): Boolean {
        return Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.PRODUCT.contains("sdk_gphone") ||
            Build.PRODUCT.contains("emulator") ||
            Build.PRODUCT.contains("simulator")
    }

    fun buildInitialSamples(nowMs: Long = System.currentTimeMillis()): List<BatterySampleEntity> {
        val totalSpanMs = 102L * 60_000L // 1h 42m
        val count = 64
        val stepMs = totalSpanMs / (count - 1)
        val startMs = nowMs - totalSpanMs

        return (0 until count).map { i ->
            val progress = i.toDouble() / (count - 1)
            val ts = startMs + i * stepMs
            // Smooth 88% -> 78% curve (exact 10% drain)
            val level = (88.0 - (progress * 10.0)).toInt().coerceIn(78, 88)

            // Realistic phases across the 1h 42m window:
            // 0..22%: Video/browsing burst | 22..52%: Screen off deep sleep + wakelock blip
            // 52..82%: Active mixed social/maps | 82..100%: Current monitoring
            val (baseMa, screenOn, tempBase) = when {
                progress < 0.22 -> Triple(-920.0 - 260.0 * sin(progress * 28.0), true, 38.4 + progress * 4.5)
                progress < 0.34 -> Triple(-480.0 - 90.0 * sin(progress * 35.0), true, 36.6)
                progress < 0.56 -> {
                    // Deep sleep trough with one wakelock spike around 0.45
                    if (progress in 0.43..0.48) Triple(-245.0, false, 33.1)
                    else Triple(-36.0 - 12.0 * sin(progress * 40.0), false, 31.4)
                }
                progress < 0.80 -> Triple(-610.0 - 180.0 * sin(progress * 30.0), true, 36.2 + (progress - 0.56) * 6.0)
                else -> Triple(-415.0 - 75.0 * sin(progress * 42.0), true, 34.8)
            }

            val voltageMv = (4128 - (progress * 186.0) + (baseMa * 0.04)).toInt().coerceIn(3780, 4200)
            val powerW = (voltageMv / 1000.0) * (baseMa / 1000.0)

            BatterySampleEntity(
                id = i.toLong() + 1L,
                timestampMs = ts,
                currentMa = baseMa,
                powerWatts = powerW,
                voltageMv = voltageMv,
                temperatureC = tempBase,
                levelPercent = level,
                isCharging = false,
                isScreenOn = screenOn,
                deepSleepPercent = 35.5f,
                avgCpuMhz = if (screenOn) 1420 else 480,
                activeWakelockCount = if (screenOn) 3 else 1
            )
        }
    }

    fun nextLiveTickSample(tick: Int, nowMs: Long = System.currentTimeMillis()): BatterySampleEntity {
        val wave = sin(tick * 0.65) * 68.0 + sin(tick * 1.7) * 26.0
        val currentMa = (-412.0 + wave).coerceIn(-680.0, -240.0)
        val voltageMv = (3942 + (wave * 0.12)).toInt()
        val powerW = (voltageMv / 1000.0) * (currentMa / 1000.0)
        val tempC = 34.8 + sin(tick * 0.2) * 0.35

        return BatterySampleEntity(
            id = nowMs,
            timestampMs = nowMs,
            currentMa = currentMa,
            powerWatts = powerW,
            voltageMv = voltageMv,
            temperatureC = tempC,
            levelPercent = 78,
            isCharging = false,
            isScreenOn = true,
            deepSleepPercent = 35.5f,
            avgCpuMhz = (1380 + (wave * 2.2).toInt()).coerceIn(900, 2100),
            activeWakelockCount = 3
        )
    }

    fun buildLiveSnapshot(tick: Int, nowMs: Long = System.currentTimeMillis()): BatterySnapshot {
        val sample = nextLiveTickSample(tick, nowMs)
        val totalTimeMs = (102L * 60_000L) + (tick * 2000L)
        val screenOnMs = (54L * 60_000L) + 18_000L + (tick * 2000L)
        val screenOffMs = (totalTimeMs - screenOnMs).coerceAtLeast(0L)
        val deepSleepMs = (36L * 60_000L) + 10_000L
        val awakeMs = (totalTimeMs - deepSleepMs).coerceAtLeast(screenOnMs)
        val awakeScreenOffMs = (awakeMs - screenOnMs).coerceAtLeast(0L)
        val deepSleepPct = ((deepSleepMs.toFloat() / totalTimeMs.toFloat()) * 100f).coerceIn(0f, 100f)

        return BatterySnapshot(
            timestampMs = nowMs,
            levelPercent = 78,
            isCharging = false,
            statusLabel = "Discharging",
            pluggedSource = "Battery",
            currentMa = sample.currentMa,
            averageCurrentMa = -435.0,
            voltageMv = sample.voltageMv,
            powerWatts = sample.powerWatts,
            temperatureC = sample.temperatureC,
            chargeCounterMah = 3518.0,
            designCapacityMah = 4650,
            fullChargeCapacityMah = 4510,
            healthPercent = 97,
            cycleCount = 142,
            healthLabel = "Good",
            technology = "Li-ion",
            chargeTimeRemainingMs = null,
            estimatedDrainRemainingMs = 8L * 3_600_000L + 5L * 60_000L,
            isScreenOn = true,
            isPowerSaveMode = false,
            thermalStatusLabel = "Nominal",
            totalTimeMs = totalTimeMs,
            screenOnTimeMs = screenOnMs,
            screenOffTimeMs = screenOffMs,
            deepSleepMs = deepSleepMs,
            awakeTimeMs = awakeMs,
            awakeScreenOffMs = awakeScreenOffMs,
            deepSleepPercent = deepSleepPct,
            timeStatsSource = "Simulated Root batterystats (10% drain)",
            sessionElapsedMs = totalTimeMs,
            sessionLevelDelta = -10,
            sessionMahDelta = 465.0,
            sessionRatePercentPerHr = -5.9,
            sessionPeakWatts = 5.42,
            sessionPeakAmps = 1.34,
            ramUsedMb = 4820L,
            ramTotalMb = 8192L,
            netRxKbps = 184.5 + abs(sin(tick * 0.9)) * 220.0,
            netTxKbps = 24.2 + abs(sin(tick * 1.1)) * 38.0,
            totalMobileBytes = 164L * 1024L * 1024L,
            totalWifiBytes = 476L * 1024L * 1024L,
            fromRootSysfs = true
        )
    }

    fun buildRootInfo(nowMs: Long = System.currentTimeMillis()): RootInfo = RootInfo(
        state = RootState.GRANTED,
        suVersion = "28.1:MAGISKSU (Emulator Sim)",
        uidSummary = "uid=0(root) gid=0(root) context=u:r:magisk:s0",
        lastCheckedMs = nowMs,
        errorHint = ""
    )

    fun buildAppUsageList(nowMs: Long = System.currentTimeMillis()): List<AppUsageTelemetry> {
        // Sums cleanly to 465.0 mAh = exactly 10.0% of 4,650 mAh cell capacity
        val cellMah = 4650.0
        val raw = listOf(
            AppUsageTelemetry(
                packageName = "com.google.android.youtube",
                appName = "YouTube",
                uid = 10214,
                isSystemApp = false,
                totalUsageTimeMs = 26L * 60_000L + 40_000L,
                screenOnTimeMs = 21L * 60_000L + 15_000L,
                screenOffTimeMs = 5L * 60_000L + 25_000L,
                foregroundTimeMs = 21L * 60_000L + 15_000L,
                backgroundTimeMs = 5L * 60_000L + 25_000L,
                foregroundServiceTimeMs = 4L * 60_000L + 10_000L,
                lastTimeUsedMs = nowMs - 6 * 60_000L,
                launchCount = 4,
                cpuUserMs = 9L * 60_000L + 12_000L,
                cpuSystemMs = 2L * 60_000L + 45_000L,
                wakelockTimeMs = 3L * 60_000L + 10_000L,
                wakelockCount = 14,
                wakelockDetails = listOf(
                    AppWakelockDetail("AudioMix", 2L * 60_000L + 5_000L, 6),
                    AppWakelockDetail("ExoPlayer:WakeLock", 65_000L, 8)
                ),
                hasActiveWakelock = false,
                rxBytes = 278L * 1024L * 1024L,
                txBytes = 6L * 1024L * 1024L,
                estimatedMah = 118.4,
                estimatedPercent = 25.5f,
                batteryCapacityPercent = ((118.4 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.android.chrome",
                appName = "Chrome",
                uid = 10188,
                isSystemApp = false,
                totalUsageTimeMs = 18L * 60_000L + 50_000L,
                screenOnTimeMs = 15L * 60_000L + 20_000L,
                screenOffTimeMs = 3L * 60_000L + 30_000L,
                foregroundTimeMs = 15L * 60_000L + 20_000L,
                backgroundTimeMs = 3L * 60_000L + 30_000L,
                foregroundServiceTimeMs = 45_000L,
                lastTimeUsedMs = nowMs - 11 * 60_000L,
                launchCount = 7,
                cpuUserMs = 6L * 60_000L + 34_000L,
                cpuSystemMs = 1L * 60_000L + 50_000L,
                wakelockTimeMs = 78_000L,
                wakelockCount = 9,
                wakelockDetails = listOf(
                    AppWakelockDetail("ChromeSyncWakeLock", 48_000L, 5),
                    AppWakelockDetail("TabMediaSession", 30_000L, 4)
                ),
                hasActiveWakelock = false,
                rxBytes = 89L * 1024L * 1024L,
                txBytes = 7L * 1024L * 1024L,
                estimatedMah = 84.2,
                estimatedPercent = 18.1f,
                batteryCapacityPercent = ((84.2 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.instagram.android",
                appName = "Instagram",
                uid = 10241,
                isSystemApp = false,
                totalUsageTimeMs = 19L * 60_000L + 12_000L,
                screenOnTimeMs = 11L * 60_000L + 5_000L,
                screenOffTimeMs = 8L * 60_000L + 7_000L,
                foregroundTimeMs = 11L * 60_000L + 5_000L,
                backgroundTimeMs = 8L * 60_000L + 7_000L,
                foregroundServiceTimeMs = 2L * 60_000L + 15_000L,
                lastTimeUsedMs = nowMs - 4 * 60_000L,
                launchCount = 9,
                cpuUserMs = 5L * 60_000L + 40_000L,
                cpuSystemMs = 1L * 60_000L + 58_000L,
                wakelockTimeMs = 4L * 60_000L + 22_000L,
                wakelockCount = 28,
                wakelockDetails = listOf(
                    AppWakelockDetail("IgBgPrefetchWakeLock (LIVE)", 2L * 60_000L + 14_000L, 1),
                    AppWakelockDetail("MqttPushClient", 88_000L, 19),
                    AppWakelockDetail("JobScheduler:Upload", 40_000L, 8)
                ),
                hasActiveWakelock = true,
                rxBytes = 132L * 1024L * 1024L,
                txBytes = 10L * 1024L * 1024L,
                estimatedMah = 72.6,
                estimatedPercent = 15.6f,
                batteryCapacityPercent = ((72.6 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Working Set",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.spotify.music",
                appName = "Spotify",
                uid = 10256,
                isSystemApp = false,
                totalUsageTimeMs = 31L * 60_000L + 45_000L,
                screenOnTimeMs = 3L * 60_000L + 10_000L,
                screenOffTimeMs = 28L * 60_000L + 35_000L,
                foregroundTimeMs = 3L * 60_000L + 10_000L,
                backgroundTimeMs = 28L * 60_000L + 35_000L,
                foregroundServiceTimeMs = 26L * 60_000L + 10_000L,
                lastTimeUsedMs = nowMs - 2 * 60_000L,
                launchCount = 3,
                cpuUserMs = 3L * 60_000L + 22_000L,
                cpuSystemMs = 1L * 60_000L + 18_000L,
                wakelockTimeMs = 6L * 60_000L + 45_000L,
                wakelockCount = 12,
                wakelockDetails = listOf(
                    AppWakelockDetail("SpotifyAudioPlayer (LIVE)", 5L * 60_000L + 12_000L, 1),
                    AppWakelockDetail("AudioOut_D", 93_000L, 11)
                ),
                hasActiveWakelock = true,
                rxBytes = 46L * 1024L * 1024L,
                txBytes = 2L * 1024L * 1024L,
                estimatedMah = 54.8,
                estimatedPercent = 11.8f,
                batteryCapacityPercent = ((54.8 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.whatsapp",
                appName = "WhatsApp",
                uid = 10233,
                isSystemApp = false,
                totalUsageTimeMs = 14L * 60_000L + 20_000L,
                screenOnTimeMs = 5L * 60_000L + 40_000L,
                screenOffTimeMs = 8L * 60_000L + 40_000L,
                foregroundTimeMs = 5L * 60_000L + 40_000L,
                backgroundTimeMs = 8L * 60_000L + 40_000L,
                foregroundServiceTimeMs = 1L * 60_000L + 40_000L,
                lastTimeUsedMs = nowMs - 8 * 60_000L,
                launchCount = 14,
                cpuUserMs = 2L * 60_000L + 18_000L,
                cpuSystemMs = 54_000L,
                wakelockTimeMs = 3L * 60_000L + 50_000L,
                wakelockCount = 34,
                wakelockDetails = listOf(
                    AppWakelockDetail("WhatsAppMessageService", 2L * 60_000L + 15_000L, 21),
                    AppWakelockDetail("GCM_CONN_ALARM", 95_000L, 13)
                ),
                hasActiveWakelock = false,
                rxBytes = 18L * 1024L * 1024L,
                txBytes = 5L * 1024L * 1024L,
                estimatedMah = 41.5,
                estimatedPercent = 8.9f,
                batteryCapacityPercent = ((41.5 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.google.android.apps.maps",
                appName = "Google Maps",
                uid = 10199,
                isSystemApp = false,
                totalUsageTimeMs = 9L * 60_000L + 35_000L,
                screenOnTimeMs = 4L * 60_000L + 50_000L,
                screenOffTimeMs = 4L * 60_000L + 45_000L,
                foregroundTimeMs = 4L * 60_000L + 50_000L,
                backgroundTimeMs = 4L * 60_000L + 45_000L,
                foregroundServiceTimeMs = 3L * 60_000L + 20_000L,
                lastTimeUsedMs = nowMs - 24 * 60_000L,
                launchCount = 2,
                cpuUserMs = 2L * 60_000L + 5_000L,
                cpuSystemMs = 48_000L,
                wakelockTimeMs = 2L * 60_000L + 55_000L,
                wakelockCount = 19,
                wakelockDetails = listOf(
                    AppWakelockDetail("GCoreFlp", 1L * 60_000L + 50_000L, 11),
                    AppWakelockDetail("NlpCollectorWakeLock", 65_000L, 8)
                ),
                hasActiveWakelock = false,
                rxBytes = 16L * 1024L * 1024L,
                txBytes = 2L * 1024L * 1024L,
                estimatedMah = 36.2,
                estimatedPercent = 7.8f,
                batteryCapacityPercent = ((36.2 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Working Set",
                isCurrentlyRunning = false,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.google.android.gms",
                appName = "Google Play Services",
                uid = 10124,
                isSystemApp = true,
                totalUsageTimeMs = 12L * 60_000L + 10_000L,
                screenOnTimeMs = 0L,
                screenOffTimeMs = 12L * 60_000L + 10_000L,
                foregroundTimeMs = 0L,
                backgroundTimeMs = 12L * 60_000L + 10_000L,
                foregroundServiceTimeMs = 4L * 60_000L + 30_000L,
                lastTimeUsedMs = nowMs - 60_000L,
                launchCount = 0,
                cpuUserMs = 1L * 60_000L + 52_000L,
                cpuSystemMs = 1L * 60_000L + 26_000L,
                wakelockTimeMs = 5L * 60_000L + 14_000L,
                wakelockCount = 47,
                wakelockDetails = listOf(
                    AppWakelockDetail("NlpWakeLock", 2L * 60_000L + 24_000L, 22),
                    AppWakelockDetail("*gms_scheduler*", 1L * 60_000L + 42_000L, 16),
                    AppWakelockDetail("CheckinService", 68_000L, 9)
                ),
                hasActiveWakelock = false,
                rxBytes = 9L * 1024L * 1024L,
                txBytes = 2L * 1024L * 1024L,
                estimatedMah = 24.6,
                estimatedPercent = 5.3f,
                batteryCapacityPercent = ((24.6 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.discord",
                appName = "Discord",
                uid = 10278,
                isSystemApp = false,
                totalUsageTimeMs = 8L * 60_000L + 15_000L,
                screenOnTimeMs = 3L * 60_000L + 25_000L,
                screenOffTimeMs = 4L * 60_000L + 50_000L,
                foregroundTimeMs = 3L * 60_000L + 25_000L,
                backgroundTimeMs = 4L * 60_000L + 50_000L,
                foregroundServiceTimeMs = 1L * 60_000L + 10_000L,
                lastTimeUsedMs = nowMs - 14 * 60_000L,
                launchCount = 5,
                cpuUserMs = 1L * 60_000L + 12_000L,
                cpuSystemMs = 34_000L,
                wakelockTimeMs = 1L * 60_000L + 42_000L,
                wakelockCount = 15,
                wakelockDetails = listOf(
                    AppWakelockDetail("DiscordGatewaySocket", 1L * 60_000L + 42_000L, 15)
                ),
                hasActiveWakelock = false,
                rxBytes = 12L * 1024L * 1024L,
                txBytes = 3L * 1024L * 1024L,
                estimatedMah = 17.9,
                estimatedPercent = 3.8f,
                batteryCapacityPercent = ((17.9 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Frequent",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "com.aistudio.voltscope.xkrmqp",
                appName = "VoltScope",
                uid = 10310,
                isSystemApp = false,
                totalUsageTimeMs = 4L * 60_000L + 50_000L,
                screenOnTimeMs = 2L * 60_000L + 45_000L,
                screenOffTimeMs = 2L * 60_000L + 5_000L,
                foregroundTimeMs = 2L * 60_000L + 45_000L,
                backgroundTimeMs = 2L * 60_000L + 5_000L,
                foregroundServiceTimeMs = 2L * 60_000L + 5_000L,
                lastTimeUsedMs = nowMs,
                launchCount = 2,
                cpuUserMs = 28_000L,
                cpuSystemMs = 14_000L,
                wakelockTimeMs = 0L,
                wakelockCount = 0,
                wakelockDetails = emptyList(),
                hasActiveWakelock = false,
                rxBytes = 0L,
                txBytes = 0L,
                estimatedMah = 8.4,
                estimatedPercent = 1.8f,
                batteryCapacityPercent = ((8.4 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            ),
            AppUsageTelemetry(
                packageName = "android",
                appName = "Android System",
                uid = 1000,
                isSystemApp = true,
                totalUsageTimeMs = 6L * 60_000L + 12_000L,
                screenOnTimeMs = 0L,
                screenOffTimeMs = 6L * 60_000L + 12_000L,
                foregroundTimeMs = 0L,
                backgroundTimeMs = 6L * 60_000L + 12_000L,
                foregroundServiceTimeMs = 0L,
                lastTimeUsedMs = nowMs - 30_000L,
                launchCount = 0,
                cpuUserMs = 44_000L,
                cpuSystemMs = 1L * 60_000L + 18_000L,
                wakelockTimeMs = 2L * 60_000L + 8_000L,
                wakelockCount = 21,
                wakelockDetails = listOf(
                    AppWakelockDetail("PowerManagerService.WakeLocks", 82_000L, 12),
                    AppWakelockDetail("ActivityManager-Launch", 46_000L, 9)
                ),
                hasActiveWakelock = false,
                rxBytes = 1L * 1024L * 1024L,
                txBytes = 412L * 1024L,
                estimatedMah = 6.4,
                estimatedPercent = 1.4f,
                batteryCapacityPercent = ((6.4 / cellMah) * 100.0).toFloat(),
                standbyBucket = "Active",
                isCurrentlyRunning = true,
                hasRootStats = true
            )
        )
        return raw
    }

    fun buildKernelSnapshot(tick: Int, nowMs: Long = System.currentTimeMillis()): KernelSnapshot {
        val sample = nextLiveTickSample(tick, nowMs)
        val deltaMs = tick * 2000L

        val activeUserspace = listOf(
            ActiveWakelockInfo(
                tag = "SpotifyAudioPlayer",
                lockType = "PARTIAL_WAKE_LOCK",
                uid = 10256,
                packageName = "com.spotify.music",
                heldDurationMs = 5L * 60_000L + 12_000L + deltaMs,
                isKernel = false
            ),
            ActiveWakelockInfo(
                tag = "IgBgPrefetchWakeLock",
                lockType = "PARTIAL_WAKE_LOCK",
                uid = 10241,
                packageName = "com.instagram.android",
                heldDurationMs = 2L * 60_000L + 14_000L + deltaMs,
                isKernel = false
            ),
            ActiveWakelockInfo(
                tag = "AudioMix",
                lockType = "PARTIAL_WAKE_LOCK",
                uid = 1041,
                packageName = "android.media.audioserver",
                heldDurationMs = 46_000L + deltaMs,
                isKernel = false
            )
        )

        val alarmWakeups = listOf(
            AlarmWakeupStat(
                packageName = "com.google.android.gms",
                appName = "Google Play Services",
                uid = 10124,
                wakeupCount = 44,
                totalRunningMs = 2L * 60_000L + 18_000L,
                topActions = listOf(
                    "com.google.android.gms.gcm.HEARTBEAT_ALARM (19)",
                    "CONTEXT_MANAGER_ALARM_WAKEUP (14)",
                    "com.google.android.location.ALARM_WAKEUP_LOCATOR (11)"
                )
            ),
            AlarmWakeupStat(
                packageName = "com.whatsapp",
                appName = "WhatsApp",
                uid = 10233,
                wakeupCount = 29,
                totalRunningMs = 1L * 60_000L + 24_000L,
                topActions = listOf(
                    "com.whatsapp.alarm.CLIENT_PING_TIMEOUT (17)",
                    "com.whatsapp.messaging.MessageService.LOGOUT_ACTION (12)"
                )
            ),
            AlarmWakeupStat(
                packageName = "com.instagram.android",
                appName = "Instagram",
                uid = 10241,
                wakeupCount = 21,
                totalRunningMs = 58_000L,
                topActions = listOf(
                    "com.facebook.rti.mqtt.keepalive.KeepaliveManager.ACTION_INEXACT_ALARM (14)",
                    "com.instagram.background.PREFETCH_FEED (7)"
                )
            ),
            AlarmWakeupStat(
                packageName = "android",
                appName = "Android System",
                uid = 1000,
                wakeupCount = 18,
                totalRunningMs = 49_000L,
                topActions = listOf(
                    "android.app.job.JOB_DEADLINE_EXPIRED (10)",
                    "com.android.server.action.NETWORK_STATS_POLL (8)"
                )
            ),
            AlarmWakeupStat(
                packageName = "com.discord",
                appName = "Discord",
                uid = 10278,
                wakeupCount = 11,
                totalRunningMs = 28_000L,
                topActions = listOf("com.discord.gateway.HEARTBEAT_WAKEUP (11)")
            )
        )

        val wakeupSources = listOf(
            KernelWakeupSource("qcom_rx_wakelock", 84, 312, 42, 4_200L + (deltaMs % 9000L), 3L * 60_000L + 42_000L, 14_200L, true),
            KernelWakeupSource("PowerManagerService.WakeLocks", 61, 142, 28, 0L, 6L * 60_000L + 15_000L, 48_000L, false),
            KernelWakeupSource("NETLINK", 129, 890, 31, 0L, 2L * 60_000L + 8_000L, 6_400L, false),
            KernelWakeupSource("ipa_ws", 54, 210, 19, 0L, 1L * 60_000L + 36_000L, 9_100L, false),
            KernelWakeupSource("alarmtimer", 38, 94, 38, 0L, 1L * 60_000L + 12_000L, 3_800L, false),
            KernelWakeupSource("hal_bluetooth_lock", 19, 77, 8, 0L, 52_000L, 8_200L, false)
        )

        val jitter = (sin(tick * 0.8) * 180.0).toInt()
        val cpuCores = listOf(
            CpuCoreInfo(0, true, (1120 + jitter).coerceIn(600, 1800), 300, 1800, "schedutil"),
            CpuCoreInfo(1, true, (1050 - jitter / 2).coerceIn(600, 1800), 300, 1800, "schedutil"),
            CpuCoreInfo(2, true, (980 + jitter / 2).coerceIn(600, 1800), 300, 1800, "schedutil"),
            CpuCoreInfo(3, true, (1240 + jitter).coerceIn(600, 1800), 300, 1800, "schedutil"),
            CpuCoreInfo(4, true, (1680 + jitter).coerceIn(800, 2400), 700, 2400, "schedutil"),
            CpuCoreInfo(5, true, (1520 - jitter).coerceIn(800, 2400), 700, 2400, "schedutil"),
            CpuCoreInfo(6, true, (1410 + jitter / 2).coerceIn(800, 2400), 700, 2400, "schedutil"),
            CpuCoreInfo(7, true, (2140 + jitter).coerceIn(900, 3000), 800, 3000, "schedutil")
        )

        val sysfsNodes = listOf(
            SysfsNode("/sys/class/power_supply/battery/status", "status", "Discharging", "Discharging", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/capacity", "capacity", "78", "78 %", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/current_now", "current_now", "${(sample.currentMa * 1000).toInt()}", String.format("%.3f A (%.0f mA)", sample.currentMa / 1000.0, sample.currentMa), "Battery"),
            SysfsNode("/sys/class/power_supply/battery/voltage_now", "voltage_now", "${sample.voltageMv * 1000}", String.format("%.3f V (%d mV)", sample.voltageMv / 1000.0, sample.voltageMv), "Battery"),
            SysfsNode("/sys/class/power_supply/battery/voltage_ocv", "voltage_ocv", "3986000", "3.986 V (3986 mV)", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/temp", "temp", "${(sample.temperatureC * 10).toInt()}", String.format("%.1f °C", sample.temperatureC), "Battery"),
            SysfsNode("/sys/class/power_supply/battery/charge_counter", "charge_counter", "3518000", "3518 mAh", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/charge_full", "charge_full", "4510000", "4510 mAh", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/charge_full_design", "charge_full_design", "4650000", "4650 mAh", "Battery"),
            SysfsNode("/sys/class/power_supply/battery/cycle_count", "cycle_count", "142", "142 cycles", "Battery"),
            SysfsNode("/sys/class/power_supply/bms/resistance", "resistance", "134000", "134.0 mΩ", "BMS"),
            SysfsNode("/sys/class/power_supply/usb/online", "online", "0", "0", "USB")
        )

        val thermalZones = listOf(
            ThermalZoneInfo("thermal_zone4", "cpu-prime-usr", 43.2 + sin(tick * 0.3) * 0.8),
            ThermalZoneInfo("thermal_zone7", "gpu-usr", 39.6 + sin(tick * 0.4) * 0.5),
            ThermalZoneInfo("thermal_zone2", "cpu-big-usr", 38.4),
            ThermalZoneInfo("thermal_zone12", "modem-5g-usr", 36.1),
            ThermalZoneInfo("thermal_zone0", "battery", sample.temperatureC),
            ThermalZoneInfo("thermal_zone15", "skin-therm", 33.2)
        )

        return KernelSnapshot(
            sysfsNodes = sysfsNodes,
            wakeupSources = wakeupSources,
            activeUserspaceWakelocks = activeUserspace,
            alarmWakeups = alarmWakeups,
            cpuCores = cpuCores,
            thermalZones = thermalZones,
            avgCpuMhz = cpuCores.map { it.curFreqMhz }.average().toInt(),
            activeKernelWakelockCount = wakeupSources.count { it.isActive },
            activeUserspaceWakelockCount = activeUserspace.size,
            totalAlarmWakeups = alarmWakeups.sumOf { it.wakeupCount },
            rootScreenOnMs = 54L * 60_000L + 18_000L + deltaMs,
            rootBatteryRealtimeMs = 102L * 60_000L + deltaMs,
            rootBatteryUptimeMs = 65L * 60_000L + 50_000L + deltaMs,
            capturedAtMs = nowMs,
            rootUsed = true
        )
    }

    fun buildSessionHistory(nowMs: Long = System.currentTimeMillis()): List<BatterySessionEntity> {
        val dayMs = 86_400_000L
        return listOf(
            BatterySessionEntity(
                id = 9001L,
                isCharging = false,
                pluggedSource = "Battery",
                startTimeMs = nowMs - 102L * 60_000L,
                endTimeMs = nowMs,
                durationMs = 102L * 60_000L,
                startLevel = 88,
                endLevel = 78,
                levelDelta = -10,
                mahDelta = 465.0,
                screenOnMs = 54L * 60_000L + 18_000L,
                screenOffMs = 47L * 60_000L + 42_000L,
                deepSleepMs = 36L * 60_000L + 10_000L,
                avgPowerWatts = -1.72,
                peakPowerWatts = 5.42,
                avgCurrentMa = -435.0,
                peakAmps = 1.34,
                avgTempC = 35.4,
                maxTempC = 39.4,
                ratePercentPerHr = -5.9
            ),
            BatterySessionEntity(
                id = 9002L,
                isCharging = true,
                pluggedSource = "AC Adapter",
                startTimeMs = nowMs - 155L * 60_000L,
                endTimeMs = nowMs - 105L * 60_000L,
                durationMs = 50L * 60_000L,
                startLevel = 24,
                endLevel = 88,
                levelDelta = 64,
                mahDelta = 2976.0,
                screenOnMs = 6L * 60_000L,
                screenOffMs = 44L * 60_000L,
                deepSleepMs = 31L * 60_000L,
                avgPowerWatts = 14.85,
                peakPowerWatts = 28.40,
                avgCurrentMa = 3560.0,
                peakAmps = 6.45,
                avgTempC = 38.6,
                maxTempC = 41.2,
                ratePercentPerHr = 76.8
            ),
            BatterySessionEntity(
                id = 9003L,
                isCharging = false,
                pluggedSource = "Battery",
                startTimeMs = nowMs - dayMs - 360L * 60_000L,
                endTimeMs = nowMs - dayMs,
                durationMs = 360L * 60_000L,
                startLevel = 92,
                endLevel = 28,
                levelDelta = -64,
                mahDelta = 2976.0,
                screenOnMs = 215L * 60_000L,
                screenOffMs = 145L * 60_000L,
                deepSleepMs = 118L * 60_000L,
                avgPowerWatts = -2.14,
                peakPowerWatts = 5.10,
                avgCurrentMa = -540.0,
                peakAmps = 1.28,
                avgTempC = 34.1,
                maxTempC = 38.5,
                ratePercentPerHr = -10.6
            ),
            BatterySessionEntity(
                id = 9004L,
                isCharging = true,
                pluggedSource = "AC Adapter",
                startTimeMs = nowMs - 2 * dayMs - 55L * 60_000L,
                endTimeMs = nowMs - 2 * dayMs,
                durationMs = 55L * 60_000L,
                startLevel = 18,
                endLevel = 96,
                levelDelta = 78,
                mahDelta = 3627.0,
                screenOnMs = 4L * 60_000L,
                screenOffMs = 51L * 60_000L,
                deepSleepMs = 42L * 60_000L,
                avgPowerWatts = 16.40,
                peakPowerWatts = 30.20,
                avgCurrentMa = 3880.0,
                peakAmps = 6.80,
                avgTempC = 37.8,
                maxTempC = 40.4,
                ratePercentPerHr = 85.1
            ),
            BatterySessionEntity(
                id = 9005L,
                isCharging = false,
                pluggedSource = "Battery",
                startTimeMs = nowMs - 2 * dayMs - 540L * 60_000L,
                endTimeMs = nowMs - 2 * dayMs - 60L * 60_000L,
                durationMs = 480L * 60_000L,
                startLevel = 76,
                endLevel = 18,
                levelDelta = -58,
                mahDelta = 2697.0,
                screenOnMs = 188L * 60_000L,
                screenOffMs = 292L * 60_000L,
                deepSleepMs = 248L * 60_000L,
                avgPowerWatts = -1.35,
                peakPowerWatts = 4.65,
                avgCurrentMa = -342.0,
                peakAmps = 1.16,
                avgTempC = 32.8,
                maxTempC = 36.9,
                ratePercentPerHr = -7.2
            ),
            BatterySessionEntity(
                id = 9006L,
                isCharging = false,
                pluggedSource = "Battery",
                startTimeMs = nowMs - 3 * dayMs - 420L * 60_000L,
                endTimeMs = nowMs - 3 * dayMs,
                durationMs = 420L * 60_000L,
                startLevel = 84,
                endLevel = 32,
                levelDelta = -52,
                mahDelta = 2418.0,
                screenOnMs = 162L * 60_000L,
                screenOffMs = 258L * 60_000L,
                deepSleepMs = 224L * 60_000L,
                avgPowerWatts = -1.42,
                peakPowerWatts = 4.20,
                avgCurrentMa = -360.0,
                peakAmps = 1.05,
                avgTempC = 31.9,
                maxTempC = 35.8,
                ratePercentPerHr = -7.4
            )
        )
    }

    fun buildSampleAlerts(nowMs: Long = System.currentTimeMillis()): List<TelemetryAlertEvent> = listOf(
        TelemetryAlertEvent(
            id = 8001L,
            type = AlertType.HIGH_DRAIN,
            title = "High Battery Drain (1340 mA)",
            message = "Discharge draw 1.340 A (5.42 W) exceeded 1200 mA threshold during YouTube + 5G playback.",
            timestampMs = nowMs - 84L * 60_000L,
            isCritical = false
        ),
        TelemetryAlertEvent(
            id = 8002L,
            type = AlertType.CHARGE_TARGET,
            title = "Charge Target Reached (88%)",
            message = "Previous AC fast charge session passed 80% target (4.312 V, peak 28.40 W).",
            timestampMs = nowMs - 108L * 60_000L,
            isCritical = false
        )
    )
}
