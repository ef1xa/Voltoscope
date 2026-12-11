package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class BatteryMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private lateinit var repository: TelemetryRepository

    override fun onCreate() {
        super.onCreate()
        repository = TelemetryRepository(applicationContext)
        ensureChannel(applicationContext)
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

        val snap = lastSnapshot
        val settings = lastSettings
        val notification = if (snap != null) {
            val (title, summary, expanded) = formatNotificationCopy(snap, settings)
            buildNotification(
                context = this,
                levelPercent = snap.levelPercent,
                isCharging = snap.isCharging,
                title = title,
                summary = summary,
                expandedText = expanded,
                includeStopAction = true
            )
        } else {
            val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val initialLevel = runCatching {
                bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
            }.getOrDefault(100).coerceIn(0, 100)
            val initialCharging = runCatching { bm?.isCharging == true }.getOrDefault(false)
            buildNotification(
                context = this,
                levelPercent = initialLevel,
                isCharging = initialCharging,
                title = "$initialLevel% • ${if (initialCharging) "Charging" else "Discharging"}",
                summary = "Live battery monitor active",
                expandedText = null,
                includeStopAction = true
            )
        }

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
            val rootInfo = repository.probeRoot()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            while (isActive) {
                val settings = runCatching { repository.preferences.settingsFlow.first() }.getOrNull()
                    ?: TelemetrySettings()
                lastSettings = settings
                val intervalMs = settings.samplingIntervalMs
                val useRoot = rootInfo.isGranted && settings.preferRootProbes

                runCatching {
                    val snapshot = repository.captureAndPersistSample(
                        useRoot = useRoot,
                        settings = settings
                    )
                    lastSnapshot = snapshot
                    val (title, summary, expanded) = formatNotificationCopy(snapshot, settings)
                    nm.notify(
                        NOTIFICATION_ID,
                        buildNotification(
                            context = this@BatteryMonitorService,
                            levelPercent = snapshot.levelPercent,
                            isCharging = snapshot.isCharging,
                            title = title,
                            summary = summary,
                            expandedText = expanded,
                            includeStopAction = true
                        )
                    )
                }.onFailure { err ->
                    AppLogger.error("Service", "Background sample error: ${err.message}")
                }
                delay(intervalMs.coerceAtLeast(1500L))
            }
        }
    }

    override fun onDestroy() {
        _isRunning.value = false
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        // Silent IMPORTANCE_DEFAULT channel ensures icon always stays visible in top status bar
        private const val CHANNEL_ID = "voltscope_pinned_status_channel"
        private const val NOTIFICATION_ID = 4109
        const val ACTION_STOP = "com.example.service.ACTION_STOP_MONITOR"
        const val ACTION_REPOST_NOTIFICATION = "com.example.service.ACTION_REPOST_NOTIFICATION"

        @Volatile
        private var lastSnapshot: BatterySnapshot? = null

        @Volatile
        private var lastSettings: TelemetrySettings = TelemetrySettings()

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
         * Updates the persistent foreground status-bar notification with latest telemetry.
         * Automatically ensures the foreground service is active so clearing notifications never removes it.
         */
        fun postNativeStatusNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings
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
            }
            val (title, summary, expanded) = formatNotificationCopy(snapshot, settings)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                NOTIFICATION_ID,
                buildNotification(
                    context = context,
                    levelPercent = snapshot.levelPercent,
                    isCharging = snapshot.isCharging,
                    title = title,
                    summary = summary,
                    expandedText = expanded,
                    includeStopAction = true
                )
            )
        }

        fun cancelNativeStatusNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID)
        }

        private fun formatNotificationCopy(
            snapshot: BatterySnapshot,
            settings: TelemetrySettings
        ): Triple<String, String, String> {
            val stateLabel = if (snapshot.isCharging) "Charging" else "Discharging"
            val sign = if (snapshot.amps >= 0) "+" else ""
            val title = if (settings.notifShowElectrical) {
                String.format(
                    Locale.US,
                    "%d%% • %s (%s%.2f W)",
                    snapshot.levelPercent,
                    stateLabel,
                    sign,
                    snapshot.powerWatts
                )
            } else {
                "${snapshot.levelPercent}% • $stateLabel"
            }

            val parts = mutableListOf<String>()
            if (settings.notifShowElectrical) {
                parts += String.format(Locale.US, "%s%.0f mA", sign, snapshot.currentMa)
            }
            if (settings.notifShowTempVoltage) {
                parts += String.format(Locale.US, "%.2f V • %.1f°C", snapshot.volts, snapshot.temperatureC)
            }
            if (settings.notifShowEta) {
                val eta = when {
                    snapshot.isCharging && snapshot.chargeTimeRemainingMs != null ->
                        "Full in ${FormatUtils.formatDuration(snapshot.chargeTimeRemainingMs)}"
                    !snapshot.isCharging && snapshot.estimatedDrainRemainingMs != null ->
                        "${FormatUtils.formatDuration(snapshot.estimatedDrainRemainingMs)} left"
                    else -> null
                }
                if (eta != null) parts += eta
            }

            val summary = if (parts.isNotEmpty()) {
                parts.joinToString("  •  ")
            } else {
                "${snapshot.levelPercent}% • ${snapshot.pluggedSource}"
            }

            val expanded = buildString {
                append(summary)
                append("\n")
                append(
                    "Screen on: ${FormatUtils.formatDuration(snapshot.screenOnTimeMs)}  •  " +
                        "Deep sleep: ${FormatUtils.formatDuration(snapshot.deepSleepMs)} (${snapshot.deepSleepPercent.toInt()}%)"
                )
            }

            return Triple(title, summary, expanded)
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
                textSize = if (level >= 100) 34f else 46f
                if (level >= 100) textScaleX = 0.86f
            }
            val fm = textPaint.fontMetrics
            val centerY = (size / 2f) - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, 65f, centerY, textPaint)

            if (isCharging) {
                canvas.drawCircle(65f, 16f, 4.5f, fillPaint)
            }

            return IconCompat.createWithBitmap(bitmap)
        }

        /**
         * Renders the full-color rounded-square battery badge colored smoothly
         * from Green (100%) to Red (0%) with the remaining percentage number next to it.
         */
        fun createLargeSocBitmap(levelPercent: Int, isCharging: Boolean): Bitmap {
            val level = levelPercent.coerceIn(0, 100)
            val socColor = socColorForLevel(level)
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val bgRect = RectF(3f, 3f, size - 3f, size - 3f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 20, 26)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, bgPaint)

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(34, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, glowPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, borderPaint)

            // Left: Color-coded vertical battery icon
            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(RectF(25f, 20f, 37f, 27f), 2.5f, 2.5f, capPaint)

            val batteryTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(45, 255, 255, 255)
                style = Paint.Style.FILL
            }
            val bodyRect = RectF(16f, 27f, 46f, 104f)
            canvas.drawRoundRect(bodyRect, 7f, 7f, batteryTrackPaint)

            val innerTop = 32f
            val innerBottom = 99f
            val fillH = (innerBottom - innerTop) * (level / 100f)
            if (fillH > 1.5f) {
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = socColor
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(
                    RectF(21f, innerBottom - fillH, 41f, innerBottom),
                    4f,
                    4f,
                    fillPaint
                )
            }

            val batteryStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            canvas.drawRoundRect(bodyRect, 7f, 7f, batteryStrokePaint)

            if (isCharging) {
                val bolt = Path().apply {
                    moveTo(33f, 44f)
                    lineTo(24f, 65f)
                    lineTo(31f, 65f)
                    lineTo(29f, 84f)
                    lineTo(38f, 61f)
                    lineTo(31f, 61f)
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
            canvas.drawText("$level", 85f, numY, numberPaint)

            val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = socColor
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = 18f
            }
            canvas.drawText("% left", 85f, 94f, pctPaint)

            return bitmap
        }

        private fun buildNotification(
            context: Context,
            levelPercent: Int,
            isCharging: Boolean,
            title: String,
            summary: String,
            expandedText: String?,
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

            val socColor = socColorForLevel(levelPercent)
            val socBadgeBitmap = createLargeSocBitmap(levelPercent, isCharging)

            // MessagingStyle replaces the left app icon slot with our full-color SoC battery badge
            // across both Pixel/AOSP and Samsung One UI, without duplicating an icon on the right.
            val batterySender = Person.Builder()
                .setName(title)
                .setIcon(IconCompat.createWithBitmap(socBadgeBitmap))
                .build()

            val messagingStyle = NotificationCompat.MessagingStyle(batterySender)
                .addMessage(expandedText ?: summary, System.currentTimeMillis(), batterySender)

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(createStatusBarIcon(levelPercent, isCharging))
                .setColor(socColor)
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(messagingStyle)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(openPending)
                .setDeleteIntent(repostPending)

            if (includeStopAction) {
                val stopIntent = Intent(context, BatteryMonitorService::class.java).apply {
                    action = ACTION_STOP
                }
                val stopPending = PendingIntent.getService(
                    context,
                    1,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, context.getString(R.string.action_bg_monitor_stop), stopPending)
            }

            return builder.build().apply {
                flags = flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            }
        }
    }
}
