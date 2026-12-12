package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import com.example.data.TelemetryRepository
import com.example.data.TelemetrySettings
import com.example.telemetry.AppLogger
import com.example.telemetry.BatterySnapshot
import com.example.telemetry.KernelSnapshot
import com.example.ui.components.FormatUtils
import com.example.ui.theme.resolveNotificationThemeColors
import com.example.widget.VoltScopeWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class NotificationMetricsDisplay(
    val rowNow: String,
    val etaText: String,
    val rowRates: String,
    val activeRateText: String,
    val idleRateText: String,
    val unpluggedTime: String,
    val unpluggedPct: String,
    val unpluggedMah: String,
    val screenOnTime: String,
    val screenOnPct: String,
    val screenOnMah: String,
    val screenOffTime: String,
    val screenOffPct: String,
    val screenOffMah: String,
    val deepSleepTime: String,
    val deepSleepPct: String,
    val deepSleepMah: String,
    val awakeTime: String,
    val awakePct: String,
    val awakeMah: String,
    val contentTitle: String
)

class BatteryMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private lateinit var repository: TelemetryRepository
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var isScreenInteractive: Boolean = true

    @Volatile
    private var pendingScreenWakeRefresh: Boolean = false

    @Volatile
    private var pendingPowerEventSample: Boolean = false

    @Volatile
    private var pendingUnplugEvent: Boolean = false

    @Volatile
    private var pendingMilestoneCheck: Boolean = false

    @Volatile
    private var lastBroadcastLevel: Int = -1

    @Volatile
    private var loggedScreenOffPause: Boolean = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    if (!loggedScreenOffPause) {
                        loggedScreenOffPause = true
                        AppLogger.info("Service", "Screen off — pausing root probes & notification redraws during idle")
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    pendingScreenWakeRefresh = true
                    wakeSignal.trySend(Unit)
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    AppLogger.info("Session", "Power connected broadcast — capturing session transition")
                    pendingPowerEventSample = true
                    wakeSignal.trySend(Unit)
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    AppLogger.info("Session", "Power disconnected broadcast — resetting app usage & starting discharge session")
                    pendingUnplugEvent = true
                    pendingPowerEventSample = true
                    wakeSignal.trySend(Unit)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val rawScale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val pct = if (rawLevel >= 0 && rawScale > 0) ((rawLevel * 100f) / rawScale).toInt().coerceIn(0, 100) else -1
                    if (pct >= 0 && pct != lastBroadcastLevel) {
                        lastBroadcastLevel = pct
                        if (!isScreenInteractive) {
                            pendingMilestoneCheck = true
                            wakeSignal.trySend(Unit)
                        }
                    }
                }
                Intent.ACTION_SHUTDOWN,
                ACTION_QUICKBOOT_POWEROFF,
                ACTION_HTC_QUICKBOOT_POWEROFF -> {
                    repository.flushActiveSessionCheckpointSync()
                    serviceScope.launch {
                        repository.flushSessionAndSampleForShutdown("device restart/shutdown")
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = TelemetryRepository.getInstance(applicationContext)
        ensureChannel(applicationContext)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SHUTDOWN)
            addAction(ACTION_QUICKBOOT_POWEROFF)
            addAction(ACTION_HTC_QUICKBOOT_POWEROFF)
        }
        ContextCompat.registerReceiver(this, screenStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppLogger.info("Service", "Background monitor service stopped by user")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val isRepost = intent?.action == ACTION_REPOST_NOTIFICATION
        if (isRepost) {
            AppLogger.info("Notification", "Cleared by user/system — immediately re-pinning to status bar")
            lastPostedSignature = null
        }

        val settings = lastSettings
        val snap = lastSnapshot ?: createBootstrapSnapshot(this)
        val notification = buildNotification(
            context = this,
            snapshot = snap,
            settings = settings
        )
        lastNotificationPostedMs = System.currentTimeMillis()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!_isRunning.value) {
            _isRunning.value = true
            AppLogger.info("Service", "Foreground battery monitor service started")
        }
        VoltScopeTileService.requestUpdate(this)
        if (monitorJob?.isActive != true) {
            startLoop()
        }
        return START_STICKY
    }

    private fun startLoop() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var rootInfo = repository.probeRoot()
            var lastRootRecheckMs = System.currentTimeMillis()
            var lastRootSysfsMs = 0L
            var lastRootBatteryStatsMs = 0L
            var lastDbPersistMs = 0L
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            while (isActive) {
                val settings = runCatching { repository.preferences.settingsFlow.first() }.getOrNull()
                    ?: lastSettings
                lastSettings = settings
                val now = System.currentTimeMillis()

                val screenOn = isScreenInteractive
                val forceWakeRefresh = pendingScreenWakeRefresh
                if (forceWakeRefresh) pendingScreenWakeRefresh = false
                val forcePowerSample = pendingPowerEventSample
                if (forcePowerSample) pendingPowerEventSample = false
                val isUnplugEvent = pendingUnplugEvent
                if (isUnplugEvent) pendingUnplugEvent = false
                val isMilestoneCheck = pendingMilestoneCheck
                if (isMilestoneCheck) pendingMilestoneCheck = false

                // While screen is off (and not a plug/unplug transition or 1% battery step), suspend cleanly
                // until ACTION_SCREEN_ON, ACTION_POWER_*, or a battery % step so VoltScope adds near-zero Awake time.
                if (!screenOn && !forcePowerSample && !isMilestoneCheck) {
                    wakeSignal.receive()
                    continue
                }

                if (isUnplugEvent) {
                    runCatching {
                        repository.onChargerUnplugged(
                            timestampMs = now,
                            useRoot = rootInfo.isGranted && settings.preferRootProbes
                        )
                    }
                }

                // Pause all root `su` calls when screen is off to keep idle drain near zero
                if (screenOn && !rootInfo.isGranted && settings.preferRootProbes && now - lastRootRecheckMs >= 30_000L) {
                    lastRootRecheckMs = now
                    rootInfo = repository.probeRoot()
                }

                val rootEnabledNow = screenOn && rootInfo.isGranted && settings.preferRootProbes

                // Refresh exact since-last-unplugged SoT/Deep Sleep/Awake/mAh from dumpsys batterystats
                // on first tick, screen wake, plug/unplug event, or every 20s while screen is on.
                val shouldRefreshBatteryStats = rootEnabledNow && (
                    lastRootBatteryStatsMs == 0L ||
                        forceWakeRefresh ||
                        forcePowerSample ||
                        (now - lastRootBatteryStatsMs) >= 20_000L
                    )
                if (shouldRefreshBatteryStats) {
                    lastRootBatteryStatsMs = now
                    runCatching { repository.sampleUnpluggedTimeStats(true) }
                        .getOrNull()
                        ?.takeIf { it.rootBatteryRealtimeMs != null || it.rootScreenOnMs != null }
                        ?.let { stats -> updateKernelSnapshot(stats) }
                }

                // Only run root sysfs probe at the sampling cadence (>= 3s) while 1s notification ticks use
                // lightweight zero-overhead Android BatteryManager APIs
                val rootCadenceMs = settings.samplingIntervalMs.coerceAtLeast(3_000L)
                val shouldUseRootThisTick = rootEnabledNow &&
                    (forceWakeRefresh || forcePowerSample || (now - lastRootSysfsMs) >= rootCadenceMs)
                if (shouldUseRootThisTick) lastRootSysfsMs = now

                val dbCadenceMs = settings.samplingIntervalMs.coerceAtLeast(2_000L)
                val shouldPersistDb = forcePowerSample || isMilestoneCheck || (screenOn && (now - lastDbPersistMs) >= dbCadenceMs)
                if (shouldPersistDb) lastDbPersistMs = now

                val effectiveSnapshot = runCatching {
                    repository.captureAndPersistSample(
                        useRoot = shouldUseRootThisTick,
                        settings = settings,
                        kernelSnapshot = latestKernelSnapshot,
                        persistSample = shouldPersistDb
                    )
                }.onFailure { err ->
                    AppLogger.error("Service", "Background sample error: ${err.message}")
                }.getOrNull()

                if (effectiveSnapshot != null && isUnplugEvent) {
                    com.example.telemetry.AlertMonitor.onPowerDisconnectedBroadcast(
                        context = this@BatteryMonitorService,
                        snapshot = effectiveSnapshot,
                        settings = settings
                    )
                }

                if (effectiveSnapshot != null) {
                    lastSnapshot = effectiveSnapshot
                    if (screenOn || forcePowerSample) {
                        val refreshMs = settings.notificationUpdateIntervalMs.coerceAtLeast(1_000L)
                        val elapsed = now - lastNotificationPostedMs
                        if (forceWakeRefresh || forcePowerSample || elapsed >= (refreshMs - 120L)) {
                            postNotificationIfChanged(
                                context = this@BatteryMonitorService,
                                nm = nm,
                                snapshot = effectiveSnapshot,
                                settings = settings,
                                force = forceWakeRefresh || forcePowerSample
                            )
                        }
                    }
                }

                val notifCadenceMs = settings.notificationUpdateIntervalMs.coerceAtLeast(1_000L)
                val sleepMs = if (settings.nativeNotificationEnabled) {
                    notifCadenceMs
                } else {
                    settings.samplingIntervalMs.coerceAtLeast(1_000L)
                }
                withTimeoutOrNull(sleepMs) { wakeSignal.receive() }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        runCatching { repository.flushActiveSessionCheckpointSync() }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runCatching { repository.flushActiveSessionCheckpointSync() }
        _isRunning.value = false
        lastPostedSignature = null
        VoltScopeTileService.requestUpdate(this)
        runCatching { unregisterReceiver(screenStateReceiver) }
        monitorJob?.cancel()
        wakeSignal.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        // Silent IMPORTANCE_HIGH channel keeps notification auto-expanded on lockscreen without sound/vibration
        private const val LEGACY_CHANNEL_ID = "voltscope_pinned_status_channel"
        private const val CHANNEL_ID = "voltscope_live_status_v2"
        private const val NOTIFICATION_ID = 4109
        const val ACTION_STOP = "com.example.service.ACTION_STOP_MONITOR"
        const val ACTION_REPOST_NOTIFICATION = "com.example.service.ACTION_REPOST_NOTIFICATION"
        private const val ACTION_QUICKBOOT_POWEROFF = "android.intent.action.QUICKBOOT_POWEROFF"
        private const val ACTION_HTC_QUICKBOOT_POWEROFF = "com.htc.intent.action.QUICKBOOT_POWEROFF"

        @Volatile
        private var lastSnapshot: BatterySnapshot? = null

        @Volatile
        private var latestKernelSnapshot: KernelSnapshot = KernelSnapshot()

        @Volatile
        private var lastSettings: TelemetrySettings = TelemetrySettings()

        @Volatile
        private var lastNotificationPostedMs: Long = 0L

        @Volatile
        private var lastPostedSignature: String? = null

        @Volatile
        private var cachedStatusIconKey: Long = -1L

        @Volatile
        private var cachedStatusIcon: IconCompat? = null

        @Volatile
        private var cachedSocPillKey: Long = -1L

        @Volatile
        private var cachedSocPillBitmap: Bitmap? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun updateKernelSnapshot(kernel: KernelSnapshot) {
            val prev = latestKernelSnapshot
            latestKernelSnapshot = kernel.copy(
                rootScreenOnMs = kernel.rootScreenOnMs ?: prev.rootScreenOnMs,
                rootBatteryRealtimeMs = kernel.rootBatteryRealtimeMs ?: prev.rootBatteryRealtimeMs,
                rootBatteryUptimeMs = kernel.rootBatteryUptimeMs ?: prev.rootBatteryUptimeMs,
                rootScreenOffRealtimeMs = kernel.rootScreenOffRealtimeMs ?: prev.rootScreenOffRealtimeMs,
                rootScreenOffUptimeMs = kernel.rootScreenOffUptimeMs ?: prev.rootScreenOffUptimeMs,
                rootScreenOnDischargeMah = kernel.rootScreenOnDischargeMah ?: prev.rootScreenOnDischargeMah,
                rootScreenOffDischargeMah = kernel.rootScreenOffDischargeMah ?: prev.rootScreenOffDischargeMah
            )
        }

        fun latestSnapshotOrBootstrap(context: Context): BatterySnapshot =
            lastSnapshot ?: createBootstrapSnapshot(context)

        fun latestSettings(): TelemetrySettings = lastSettings

        /**
         * Smoothly maps battery state of charge (0..100%) from vivid Red (0%) -> Amber (50%) -> Emerald Green (100%).
         */
        fun socColorForLevel(levelPercent: Int): Int {
            val fraction = levelPercent.coerceIn(0, 100) / 100f
            val hue = fraction * 135f
            val sat = 0.88f - 0.08f * fraction
            val value = 0.94f - 0.06f * fraction
            return Color.HSVToColor(floatArrayOf(hue, sat, value))
        }

        fun cardBackgroundForLevel(levelPercent: Int): Int {
            return when (levelPercent.coerceIn(0, 100)) {
                in 0..15 -> R.drawable.bg_notif_card_critical
                in 16..30 -> R.drawable.bg_notif_card_low
                in 31..55 -> R.drawable.bg_notif_card_mid
                in 56..79 -> R.drawable.bg_notif_card_good
                else -> R.drawable.bg_notif_card_high
            }
        }

        /**
         * Rich saturated card background colors for Android's full-width setColorized(true)
         * foreground notification, guaranteeing high contrast for crisp white text at all SoC levels.
         */
        fun colorizedCardColorForLevel(levelPercent: Int): Int {
            return when (levelPercent.coerceIn(0, 100)) {
                in 0..15 -> 0xFF8A151B.toInt()   // Deep crimson
                in 16..30 -> 0xFF8C3010.toInt()  // Deep burnt orange
                in 31..55 -> 0xFF78490A.toInt()  // Deep warm amber
                in 56..79 -> 0xFF14532D.toInt()  // Deep forest green
                else -> 0xFF065E2A.toInt()       // Rich emerald green
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            lastPostedSignature = null
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.monitor_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.monitor_channel_desc)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(channel)
            }
        }

        /**
         * Shares the latest UI snapshot with the service. When the service is already running,
         * non-forced calls let the single 1-second service loop own notification updates to eliminate
         * dual-writer flicker; [force] = true (e.g. changing font size or toggles) updates immediately.
         */
        fun postNativeStatusNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            force: Boolean = false
        ) {
            lastSnapshot = snapshot
            lastSettings = settings
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            ensureChannel(context)
            if (!_isRunning.value && (settings.nativeNotificationEnabled || settings.keepAliveBackground)) {
                runCatching { start(context) }
                return
            }
            // Single writer: while service loop is running, only post directly on explicit user setting changes
            if (_isRunning.value && !force) return

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            postNotificationIfChanged(
                context = context,
                nm = nm,
                snapshot = snapshot,
                settings = settings,
                force = force
            )
        }

        fun cancelNativeStatusNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
            lastPostedSignature = null
        }

        private fun postNotificationIfChanged(
            context: Context,
            nm: NotificationManager,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            force: Boolean
        ) {
            val display = formatMetricsDisplay(snapshot, settings)
            val signature = buildString {
                append(snapshot.levelPercent).append('|')
                append(snapshot.isCharging).append('|')
                append(settings.notificationFontSizeSp).append('|')
                append(settings.lockscreenNotificationEnabled).append('|')
                append(settings.themeMode).append('|')
                append(settings.popularTheme).append('|')
                append(settings.accentPreset).append('|')
                append(settings.amoledPureBlack).append('|')
                append(display.rowNow).append('|')
                append(if (settings.notifShowEta) display.etaText else "").append('|')
                append(display.activeRateText).append('|')
                append(display.idleRateText).append('|')
                append(display.unpluggedTime).append(display.unpluggedPct).append(display.unpluggedMah).append('|')
                append(display.screenOnTime).append(display.screenOnPct).append(display.screenOnMah).append('|')
                append(display.screenOffTime).append(display.screenOffPct).append(display.screenOffMah).append('|')
                append(display.deepSleepTime).append(display.deepSleepPct).append(display.deepSleepMah).append('|')
                append(display.awakeTime).append(display.awakePct).append(display.awakeMah)
            }
            if (!force && signature == lastPostedSignature) return
            lastPostedSignature = signature
            lastNotificationPostedMs = System.currentTimeMillis()

            nm.notify(
                NOTIFICATION_ID,
                buildNotification(
                    context = context,
                    snapshot = snapshot,
                    settings = settings,
                    preformatted = display
                )
            )
            VoltScopeWidgetProvider.updateAllWidgets(context, snapshot, settings, force = force)
        }

        fun formatMetricsDisplay(
            snapshot: BatterySnapshot,
            settings: TelemetrySettings
        ): NotificationMetricsDisplay {
            val sign = if (snapshot.currentMa > 0.5) "+" else ""
            val etaText = when {
                snapshot.isCharging && snapshot.chargeTimeRemainingMs != null ->
                    "Full ${FormatUtils.formatDuration(snapshot.chargeTimeRemainingMs)}"
                !snapshot.isCharging && snapshot.estimatedDrainRemainingMs != null ->
                    "${FormatUtils.formatDuration(snapshot.estimatedDrainRemainingMs)} left"
                snapshot.isCharging -> "Charging"
                else -> "Est. --"
            }

            val nowParts = buildList {
                if (settings.notifShowElectrical) {
                    add(String.format(Locale.US, "%s%.0f mA", sign, snapshot.currentMa))
                    add(String.format(Locale.US, "%s%.2f W", sign, snapshot.powerWatts))
                }
                if (settings.notifShowTempVoltage) {
                    add(String.format(Locale.US, "%.1f°C", snapshot.temperatureC))
                }
            }
            val rowNow = if (nowParts.isNotEmpty()) {
                nowParts.joinToString(" · ")
            } else {
                String.format(
                    Locale.US,
                    "%s%.0f mA · %.2f W · %.1f°C",
                    sign,
                    snapshot.currentMa,
                    snapshot.powerWatts,
                    snapshot.temperatureC
                )
            }

            val activeRateText = String.format(Locale.US, "Active %.1f%%/h", snapshot.activeRatePercentPerHr)
            val idleRateText = String.format(Locale.US, "Idle %.1f%%/h", snapshot.idleRatePercentPerHr)
            val rowRates = "$activeRateText · $idleRateText"

            val unpluggedUsedPct = (snapshot.screenOnUsedPercent + snapshot.screenOffUsedPercent).coerceAtLeast(0.0)
            val unpluggedUsedMah = (snapshot.screenOnUsedMah + snapshot.screenOffUsedMah).coerceAtLeast(0.0)

            return NotificationMetricsDisplay(
                rowNow = rowNow,
                etaText = etaText,
                rowRates = rowRates,
                activeRateText = activeRateText,
                idleRateText = idleRateText,
                unpluggedTime = FormatUtils.formatDuration(snapshot.totalTimeMs),
                unpluggedPct = String.format(Locale.US, "%.1f%%", unpluggedUsedPct),
                unpluggedMah = String.format(Locale.US, "%.0f mAh", unpluggedUsedMah),
                screenOnTime = FormatUtils.formatDuration(snapshot.screenOnTimeMs),
                screenOnPct = String.format(Locale.US, "%.1f%%", snapshot.screenOnUsedPercent),
                screenOnMah = String.format(Locale.US, "%.0f mAh", snapshot.screenOnUsedMah),
                screenOffTime = FormatUtils.formatDuration(snapshot.screenOffTimeMs),
                screenOffPct = String.format(Locale.US, "%.1f%%", snapshot.screenOffUsedPercent),
                screenOffMah = String.format(Locale.US, "%.0f mAh", snapshot.screenOffUsedMah),
                deepSleepTime = FormatUtils.formatDuration(snapshot.deepSleepMs),
                deepSleepPct = String.format(Locale.US, "%.1f%%", snapshot.deepSleepUsedPercent),
                deepSleepMah = String.format(Locale.US, "%.0f mAh", snapshot.deepSleepUsedMah),
                awakeTime = FormatUtils.formatDuration(snapshot.awakeScreenOffMs),
                awakePct = String.format(Locale.US, "%.1f%%", snapshot.awakeScreenOffUsedPercent),
                awakeMah = String.format(Locale.US, "%.0f mAh", snapshot.awakeScreenOffUsedMah),
                contentTitle = "${snapshot.levelPercent}% · $rowNow"
            )
        }

        private fun createBootstrapSnapshot(context: Context): BatterySnapshot {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = runCatching {
                bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
            }.getOrDefault(100).coerceIn(0, 100)
            val charging = runCatching { bm?.isCharging == true }.getOrDefault(false)
            return BatterySnapshot(
                levelPercent = level,
                isCharging = charging,
                statusLabel = if (charging) "Charging" else "Discharging"
            )
        }

        /**
         * Cached status-bar icon displaying a mini battery gauge on the left and remaining % next to it.
         * Caching by (levelPercent, isCharging) prevents SystemUI bitmap re-decode flicker on 1s ticks.
         */
        fun createStatusBarIcon(levelPercent: Int, isCharging: Boolean): IconCompat {
            val level = levelPercent.coerceIn(0, 100)
            val cacheKey = (level.toLong() shl 1) or (if (isCharging) 1L else 0L)
            cachedStatusIcon?.takeIf { cachedStatusIconKey == cacheKey }?.let { return it }

            val size = 96
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }

            // Mini vertical battery icon on the left side
            canvas.drawRoundRect(RectF(12f, 12f, 24f, 18f), 2f, 2f, fillPaint)
            canvas.drawRoundRect(RectF(5f, 19f, 31f, 82f), 5f, 5f, strokePaint)

            val innerTop = 24f
            val innerBottom = 77f
            val innerHeight = (innerBottom - innerTop) * (level / 100f)
            if (innerHeight > 1f) {
                canvas.drawRoundRect(
                    RectF(10f, innerBottom - innerHeight, 26f, innerBottom),
                    2f,
                    2f,
                    fillPaint
                )
            }

            // Percentage left number directly next to the battery icon
            val label = level.toString()
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = when {
                    level >= 100 -> 34f
                    level >= 10 -> 44f
                    else -> 48f
                }
                if (level >= 100) textScaleX = 0.85f
            }
            val fm = textPaint.fontMetrics
            val centerY = size / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, 65f, centerY, textPaint)

            if (isCharging) {
                canvas.drawCircle(65f, 16f, 5f, fillPaint)
            }

            return IconCompat.createWithBitmap(bitmap).also {
                cachedStatusIconKey = cacheKey
                cachedStatusIcon = it
            }
        }

        /**
         * Cached rounded pill badge matching the VoltScope card preview:
         * tinted border + mini vertical color-coded battery gauge + bold percentage text.
         * Cached by (levelPercent, isCharging) for zero allocation and zero flicker on 1s ticks.
         */
        fun createSocPillBitmap(levelPercent: Int, isCharging: Boolean): Bitmap {
            val level = levelPercent.coerceIn(0, 100)
            val cacheKey = (level.toLong() shl 1) or (if (isCharging) 1L else 0L)
            cachedSocPillBitmap?.takeIf { cachedSocPillKey == cacheKey && !it.isRecycled }?.let { return it }

            val width = 180
            val height = 102
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val socColor = socColorForLevel(level)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(36, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(195, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.STROKE
                strokeWidth = 4.2f
            }
            val pillRect = RectF(3f, 3f, width - 3f, height - 3f)
            canvas.drawRoundRect(pillRect, 28f, 28f, bgPaint)
            canvas.drawRoundRect(pillRect, 28f, 28f, borderPaint)

            // Mini vertical battery icon on left of pill
            val battStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.STROKE
                strokeWidth = 4.2f
            }
            val battFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.FILL
            }
            val battLeft = 22f
            val battRight = 54f
            val battTop = 21f
            val battBottom = 81f
            // Top terminal cap
            canvas.drawRoundRect(RectF(32f, 15f, 44f, 21f), 2f, 2f, battFill)
            // Outer body
            canvas.drawRoundRect(RectF(battLeft, battTop, battRight, battBottom), 7f, 7f, battStroke)
            // Dynamic inner charge bar
            val innerTop = battTop + 5.5f
            val innerBottom = battBottom - 5.5f
            val fillFrac = (level / 100f).coerceIn(if (level > 0) 0.06f else 0f, 1f)
            val fillHeight = (innerBottom - innerTop) * fillFrac
            if (fillHeight > 1f) {
                canvas.drawRoundRect(
                    RectF(battLeft + 5.5f, innerBottom - fillHeight, battRight - 5.5f, innerBottom),
                    3f,
                    3f,
                    battFill
                )
            }

            // Bold monospace percentage next to the mini battery
            val pctText = if (isCharging) "$level%⚡" else "$level%"
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = when {
                    pctText.length >= 5 -> 30f
                    pctText.length == 4 -> 35f
                    pctText.length == 3 -> 41f
                    else -> 44f
                }
            }
            val fm = textPaint.fontMetrics
            val textCenterX = 114f
            val textCenterY = height / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(pctText, textCenterX, textCenterY, textPaint)

            cachedSocPillKey = cacheKey
            cachedSocPillBitmap = bitmap
            return bitmap
        }

        private fun buildNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            preformatted: NotificationMetricsDisplay? = null
        ): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Re-pin immediately if Android 14+ allows clearing notifications via "Clear all"
            val repostIntent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_REPOST_NOTIFICATION
            }
            val repostPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    2,
                    repostIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context,
                    2,
                    repostIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            val themeColors = resolveNotificationThemeColors(context, settings)
            val cardColor = themeColors.cardBackground
            val display = preformatted ?: formatMetricsDisplay(snapshot, settings)
            val bodySp = settings.notificationFontSizeSp.coerceIn(10, 20).toFloat()
            val headerSp = (bodySp + 2f).coerceAtMost(22f)
            val ratesSp = (bodySp - 0.5f).coerceAtLeast(9.5f)
            val bolt = if (snapshot.isCharging) "⚡" else ""
            val batteryHeaderText = if (settings.notifShowEta) {
                "${snapshot.levelPercent}%$bolt · ${display.etaText}"
            } else {
                "${snapshot.levelPercent}%$bolt"
            }
            val headline = display.rowNow

            val fullCardViews = RemoteViews(context.packageName, R.layout.notification_battery_expanded).apply {
                setTextViewText(R.id.notif_row_now, headline)
                setTextViewTextSize(R.id.notif_row_now, TypedValue.COMPLEX_UNIT_SP, headerSp)
                setTextColor(R.id.notif_row_now, themeColors.primaryText)

                setTextViewText(R.id.notif_row_rates, display.rowRates)
                setTextViewTextSize(R.id.notif_row_rates, TypedValue.COMPLEX_UNIT_SP, ratesSp)
                setTextColor(R.id.notif_row_rates, themeColors.secondaryText)

                val socLineColor = socColorForLevel(snapshot.levelPercent)
                setProgressBar(
                    R.id.notif_battery_progress,
                    100,
                    snapshot.levelPercent.coerceIn(0, 100),
                    false
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setColorStateList(
                        R.id.notif_battery_progress,
                        "setProgressTintList",
                        ColorStateList.valueOf(socLineColor)
                    )
                    setColorStateList(
                        R.id.notif_battery_progress,
                        "setProgressBackgroundTintList",
                        ColorStateList.valueOf(themeColors.progressTrack)
                    )
                }

                val bodyIds = intArrayOf(
                    R.id.notif_label_unplugged, R.id.notif_unplugged_time, R.id.notif_unplugged_pct, R.id.notif_unplugged_mah,
                    R.id.notif_label_screen_on, R.id.notif_screen_on_time, R.id.notif_screen_on_pct, R.id.notif_screen_on_mah,
                    R.id.notif_label_screen_off, R.id.notif_screen_off_time, R.id.notif_screen_off_pct, R.id.notif_screen_off_mah,
                    R.id.notif_label_deep_sleep, R.id.notif_deep_sleep_time, R.id.notif_deep_sleep_pct, R.id.notif_deep_sleep_mah,
                    R.id.notif_label_awake, R.id.notif_awake_time, R.id.notif_awake_pct, R.id.notif_awake_mah
                )
                for (id in bodyIds) {
                    setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, bodySp)
                }

                setTextColor(R.id.notif_label_unplugged, themeColors.accent)
                setTextColor(R.id.notif_label_screen_on, themeColors.screenOnLabel)
                setTextColor(R.id.notif_label_screen_off, themeColors.screenOffLabel)
                setTextColor(R.id.notif_label_deep_sleep, themeColors.deepSleepLabel)
                setTextColor(R.id.notif_label_awake, themeColors.awakeLabel)

                val primaryValueIds = intArrayOf(
                    R.id.notif_unplugged_time, R.id.notif_unplugged_pct,
                    R.id.notif_screen_on_time, R.id.notif_screen_on_pct,
                    R.id.notif_screen_off_time, R.id.notif_screen_off_pct,
                    R.id.notif_deep_sleep_time, R.id.notif_deep_sleep_pct,
                    R.id.notif_awake_time, R.id.notif_awake_pct
                )
                for (id in primaryValueIds) {
                    setTextColor(id, themeColors.primaryText)
                }

                val secondaryValueIds = intArrayOf(
                    R.id.notif_unplugged_mah,
                    R.id.notif_screen_on_mah,
                    R.id.notif_screen_off_mah,
                    R.id.notif_deep_sleep_mah,
                    R.id.notif_awake_mah
                )
                for (id in secondaryValueIds) {
                    setTextColor(id, themeColors.secondaryText)
                }

                setTextViewText(R.id.notif_unplugged_time, display.unpluggedTime)
                setTextViewText(R.id.notif_unplugged_pct, display.unpluggedPct)
                setTextViewText(R.id.notif_unplugged_mah, display.unpluggedMah)

                setTextViewText(R.id.notif_screen_on_time, display.screenOnTime)
                setTextViewText(R.id.notif_screen_on_pct, display.screenOnPct)
                setTextViewText(R.id.notif_screen_on_mah, display.screenOnMah)

                setTextViewText(R.id.notif_screen_off_time, display.screenOffTime)
                setTextViewText(R.id.notif_screen_off_pct, display.screenOffPct)
                setTextViewText(R.id.notif_screen_off_mah, display.screenOffMah)

                setTextViewText(R.id.notif_deep_sleep_time, display.deepSleepTime)
                setTextViewText(R.id.notif_deep_sleep_pct, display.deepSleepPct)
                setTextViewText(R.id.notif_deep_sleep_mah, display.deepSleepMah)

                setTextViewText(R.id.notif_awake_time, display.awakeTime)
                setTextViewText(R.id.notif_awake_pct, display.awakePct)
                setTextViewText(R.id.notif_awake_mah, display.awakeMah)
            }

            val lockscreenVisibility = if (settings.lockscreenNotificationEnabled) {
                NotificationCompat.VISIBILITY_PUBLIC
            } else {
                NotificationCompat.VISIBILITY_SECRET
            }

            // Full screen-wide colorized Foreground Service notification (OctoApp style):
            // SystemUI paints the entire notification card in cardColor while our transparent
            // DecoratedCustomViewStyle layout renders crisp white text, battery progress bar,
            // and 5 aligned rows directly on top with zero nested card chrome.
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(createStatusBarIcon(snapshot.levelPercent, snapshot.isCharging))
                .setColor(cardColor)
                .setColorized(true)
                .setSubText(batteryHeaderText)
                .setContentTitle(headline)
                .setContentText(display.rowRates)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(fullCardViews)
                .setCustomBigContentView(fullCardViews)
                .setCustomHeadsUpContentView(fullCardViews)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setSortKey("0000")
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setVisibility(lockscreenVisibility)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(openPending)
                .setDeleteIntent(repostPending)

            return builder.build().apply {
                flags = flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            }
        }
    }
}
