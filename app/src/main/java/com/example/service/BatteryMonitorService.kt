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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
import com.example.ui.components.FormatUtils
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
    val rowRates: String,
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

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    AppLogger.info("Service", "Screen off — paused root probes & notification redraws")
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    pendingScreenWakeRefresh = true
                    wakeSignal.trySend(Unit)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = TelemetryRepository(applicationContext)
        ensureChannel(applicationContext)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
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
        }

        val settings = lastSettings
        val snap = lastSnapshot ?: createBootstrapSnapshot(this)
        val notification = buildNotification(
            context = this,
            snapshot = snap,
            settings = settings,
            includeStopAction = true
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
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            while (isActive) {
                val settings = runCatching { repository.preferences.settingsFlow.first() }.getOrNull()
                    ?: TelemetrySettings()
                lastSettings = settings
                val now = System.currentTimeMillis()

                val screenOn = isScreenInteractive
                val forceWakeRefresh = pendingScreenWakeRefresh
                if (forceWakeRefresh) pendingScreenWakeRefresh = false

                // Pause all root `su` calls when screen is off to keep idle drain near zero
                if (screenOn && !rootInfo.isGranted && settings.preferRootProbes && now - lastRootRecheckMs >= 30_000L) {
                    lastRootRecheckMs = now
                    rootInfo = repository.probeRoot()
                }

                val useRoot = screenOn && rootInfo.isGranted && settings.preferRootProbes

                // If the foreground ViewModel recently captured a fresh snapshot, reuse it without duplicating work
                val externalSnap = lastUiSnapshot
                val externalFresh = externalSnap != null && (now - externalSnap.timestampMs) < 6_000L

                val effectiveSnapshot = if (externalFresh && externalSnap != null && !forceWakeRefresh) {
                    externalSnap
                } else {
                    runCatching {
                        repository.captureAndPersistSample(
                            useRoot = useRoot,
                            settings = settings
                        )
                    }.onFailure { err ->
                        AppLogger.error("Service", "Background sample error: ${err.message}")
                    }.getOrNull()
                }

                if (effectiveSnapshot != null) {
                    lastSnapshot = effectiveSnapshot
                    // Skip notification redraws while screen is off; refresh immediately on wake or configured interval
                    if (screenOn) {
                        val refreshMs = settings.notificationUpdateIntervalMs.coerceAtLeast(5_000L)
                        if (forceWakeRefresh || (now - lastNotificationPostedMs) >= refreshMs) {
                            lastNotificationPostedMs = now
                            nm.notify(
                                NOTIFICATION_ID,
                                buildNotification(
                                    context = this@BatteryMonitorService,
                                    snapshot = effectiveSnapshot,
                                    settings = settings,
                                    includeStopAction = true
                                )
                            )
                        }
                    }
                }

                val sleepMs = when {
                    !screenOn -> 60_000L // Screen off: zero wakelocks, deep sleep friendly, 60s max wake cadence
                    externalFresh -> settings.notificationUpdateIntervalMs.coerceIn(5_000L, 15_000L)
                    else -> settings.samplingIntervalMs.coerceAtLeast(5_000L)
                }
                withTimeoutOrNull(sleepMs) { wakeSignal.receive() }
            }
        }
    }

    override fun onDestroy() {
        _isRunning.value = false
        runCatching { unregisterReceiver(screenStateReceiver) }
        monitorJob?.cancel()
        wakeSignal.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        // Silent IMPORTANCE_DEFAULT channel keeps the icon visible in status bar & lockscreen without sound/vibration
        private const val CHANNEL_ID = "voltscope_pinned_status_channel"
        private const val NOTIFICATION_ID = 4109
        const val ACTION_STOP = "com.example.service.ACTION_STOP_MONITOR"
        const val ACTION_REPOST_NOTIFICATION = "com.example.service.ACTION_REPOST_NOTIFICATION"

        @Volatile
        private var lastSnapshot: BatterySnapshot? = null

        @Volatile
        private var lastUiSnapshot: BatterySnapshot? = null

        @Volatile
        private var lastSettings: TelemetrySettings = TelemetrySettings()

        @Volatile
        private var lastNotificationPostedMs: Long = 0L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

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
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.monitor_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.monitor_channel_desc)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            }
        }

        /**
         * Shares the latest ViewModel snapshot with the foreground service and updates the
         * pinned status/lockscreen notification strictly on the configured refresh interval
         * (unless [force] is true, e.g., when the user changes a notification toggle).
         */
        fun postNativeStatusNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            force: Boolean = false
        ) {
            lastUiSnapshot = snapshot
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

            val now = System.currentTimeMillis()
            val minIntervalMs = settings.notificationUpdateIntervalMs.coerceAtLeast(5_000L)
            if (!force && (now - lastNotificationPostedMs) < minIntervalMs) {
                return
            }
            lastNotificationPostedMs = now

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                NOTIFICATION_ID,
                buildNotification(
                    context = context,
                    snapshot = snapshot,
                    settings = settings,
                    includeStopAction = true
                )
            )
        }

        fun cancelNativeStatusNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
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
                if (settings.notifShowEta) {
                    add(etaText)
                }
            }
            val rowNow = if (nowParts.isNotEmpty()) {
                nowParts.joinToString(" · ")
            } else {
                String.format(
                    Locale.US,
                    "%s%.0f mA · %.2f W · %.1f°C · %s",
                    sign,
                    snapshot.currentMa,
                    snapshot.powerWatts,
                    snapshot.temperatureC,
                    etaText
                )
            }

            val rowRates = String.format(
                Locale.US,
                "Active %.1f%%/h  ·  Idle %.1f%%/h",
                snapshot.activeRatePercentPerHr,
                snapshot.idleRatePercentPerHr
            )

            return NotificationMetricsDisplay(
                rowNow = rowNow,
                rowRates = rowRates,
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
         * Renders a crisp status-bar icon displaying a mini battery gauge on the left
         * and the remaining percentage number directly next to it on the right.
         */
        fun createStatusBarIcon(levelPercent: Int, isCharging: Boolean): IconCompat {
            val level = levelPercent.coerceIn(0, 100)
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

            return IconCompat.createWithBitmap(bitmap)
        }

        /**
         * Renders a full-color SoC battery badge (green at 100% -> amber -> red at 0%)
         * with the percentage left number next to the battery icon.
         */
        fun createLargeSocBitmap(levelPercent: Int, isCharging: Boolean): Bitmap {
            val level = levelPercent.coerceIn(0, 100)
            val socColor = socColorForLevel(level)
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(242, 18, 22, 30)
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
            }
            canvas.drawRoundRect(RectF(4f, 4f, size - 4f, size - 4f), 28f, 28f, bgPaint)
            canvas.drawRoundRect(RectF(4f, 4f, size - 4f, size - 4f), 28f, 28f, borderPaint)

            // Left: Color-coded vertical battery gauge
            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.FILL
            }
            val bodyStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            canvas.drawRoundRect(RectF(28f, 22f, 42f, 29f), 2f, 2f, capPaint)
            canvas.drawRoundRect(RectF(18f, 30f, 52f, 104f), 7f, 7f, bodyStroke)

            val fillTop = 35f
            val fillBottom = 99f
            val fillHeight = (fillBottom - fillTop) * (level / 100f)
            if (fillHeight > 1f) {
                canvas.drawRoundRect(
                    RectF(23f, fillBottom - fillHeight, 47f, fillBottom),
                    4f,
                    4f,
                    capPaint
                )
            }

            if (isCharging) {
                val bolt = Path().apply {
                    moveTo(37f, 48f)
                    lineTo(27f, 67f)
                    lineTo(35f, 67f)
                    lineTo(32f, 84f)
                    lineTo(44f, 61f)
                    lineTo(35f, 61f)
                    close()
                }
                val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.FILL
                }
                canvas.drawPath(bolt, boltPaint)
            }

            // Right: Percentage number directly next to the battery icon
            val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = if (level >= 100) 32f else 38f
                if (level >= 100) textScaleX = 0.88f
            }
            val numFm = numberPaint.fontMetrics
            val numY = 62f - (numFm.ascent + numFm.descent) / 2f
            canvas.drawText("$level", 87f, numY, numberPaint)

            val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = 18f
            }
            canvas.drawText("% left", 87f, 94f, pctPaint)

            return bitmap
        }

        private fun buildNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            includeStopAction: Boolean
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

            val socColor = socColorForLevel(snapshot.levelPercent)
            val socBadgeBitmap = createLargeSocBitmap(snapshot.levelPercent, snapshot.isCharging)
            val display = formatMetricsDisplay(snapshot, settings)

            fun populateAllRows(layoutResId: Int): RemoteViews =
                RemoteViews(context.packageName, layoutResId).apply {
                    setImageViewBitmap(R.id.notif_soc_badge, socBadgeBitmap)
                    setTextViewText(R.id.notif_row_now, display.rowNow)
                    setTextViewText(R.id.notif_row_rates, display.rowRates)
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

            val compactAllRowsViews = populateAllRows(R.layout.notification_battery_collapsed)
            val expandedAllRowsViews = populateAllRows(R.layout.notification_battery_expanded)

            val lockscreenVisibility = if (settings.lockscreenNotificationEnabled) {
                NotificationCompat.VISIBILITY_PUBLIC
            } else {
                NotificationCompat.VISIBILITY_SECRET
            }

            // Undecorated custom RemoteViews removes the original VoltScope launcher icon
            // from the notification shade/lockscreen and keeps all 6 rows expanded at all times.
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(createStatusBarIcon(snapshot.levelPercent, snapshot.isCharging))
                .setColor(socColor)
                .setCustomContentView(compactAllRowsViews)
                .setCustomBigContentView(expandedAllRowsViews)
                .setCustomHeadsUpContentView(compactAllRowsViews)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(lockscreenVisibility)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(openPending)
                .setDeleteIntent(repostPending)

            return builder.build().apply {
                flags = flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            }
        }
    }
}
