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
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import com.example.data.TelemetryRepository
import com.example.data.TelemetrySettings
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
            stopSelf()
            return START_NOT_STICKY
        }

        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val initialLevel = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        }.getOrDefault(100).coerceIn(0, 100)
        val initialCharging = runCatching {
            bm?.isCharging == true
        }.getOrDefault(false)

        val initialNotification = buildNotification(
            context = this,
            levelPercent = initialLevel,
            isCharging = initialCharging,
            title = "$initialLevel% • ${getString(R.string.monitor_notification_title)}",
            summary = "Monitoring battery telemetry in background…",
            expandedText = null,
            includeStopAction = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        _isRunning.value = true
        startLoop()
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
                val intervalMs = settings.samplingIntervalMs
                val useRoot = rootInfo.isGranted && settings.preferRootProbes

                runCatching {
                    val snapshot = repository.captureAndPersistSample(
                        useRoot = useRoot,
                        settings = settings
                    )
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
        private const val CHANNEL_ID = "voltscope_telemetry_channel"
        private const val NOTIFICATION_ID = 4109
        private const val STATUS_ONLY_NOTIFICATION_ID = 4110
        const val ACTION_STOP = "com.example.service.ACTION_STOP_MONITOR"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        /**
         * Smoothly maps battery state of charge (0..100%) from vivid Red (0%) -> Amber (50%) -> Emerald Green (100%).
         */
        fun socColorForLevel(levelPercent: Int): Int {
            val fraction = levelPercent.coerceIn(0, 100) / 100f
            val hue = fraction * 135f // 0° red -> 45° orange/amber -> 135° green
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
            context.startService(intent)
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.monitor_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.monitor_channel_desc)
                    setShowBadge(false)
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            }
        }

        /**
         * Posts or updates a native Android status-bar notification with a state-of-charge
         * color-coded battery icon, percentage left number next to it, and live basic telemetry.
         */
        fun postNativeStatusNotification(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            ensureChannel(context)
            val (title, summary, expanded) = formatNotificationCopy(snapshot, settings)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val id = if (_isRunning.value) NOTIFICATION_ID else STATUS_ONLY_NOTIFICATION_ID
            nm.notify(
                id,
                buildNotification(
                    context = context,
                    levelPercent = snapshot.levelPercent,
                    isCharging = snapshot.isCharging,
                    title = title,
                    summary = summary,
                    expandedText = expanded,
                    includeStopAction = _isRunning.value
                )
            )
        }

        fun cancelNativeStatusNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(STATUS_ONLY_NOTIFICATION_ID)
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
         * (Android automatically tints the status bar small icon and applies setColor() in the shade.)
         */
        private fun createStatusBarIcon(levelPercent: Int, isCharging: Boolean): IconCompat {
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

            // Mini vertical battery icon on the left side (x: 4..32, y: 18..82)
            val capRect = RectF(12f, 12f, 24f, 18f)
            canvas.drawRoundRect(capRect, 2f, 2f, fillPaint)

            val bodyRect = RectF(5f, 19f, 31f, 82f)
            canvas.drawRoundRect(bodyRect, 5f, 5f, strokePaint)

            val innerTop = 24f
            val innerBottom = 77f
            val innerHeight = (innerBottom - innerTop) * (level / 100f)
            if (innerHeight > 1f) {
                val fillRect = RectF(10f, innerBottom - innerHeight, 26f, innerBottom)
                canvas.drawRoundRect(fillRect, 2f, 2f, fillPaint)
            }

            // Percentage left number directly next to the battery icon (x: 37..95)
            val label = level.toString()
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = when {
                    level >= 100 -> 34f
                    else -> 46f
                }
                if (level >= 100) {
                    textScaleX = 0.86f
                }
            }
            val fm = textPaint.fontMetrics
            val centerY = (size / 2f) - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, 65f, centerY, textPaint)

            // Tiny charging indicator dot above number when charging
            if (isCharging) {
                canvas.drawCircle(65f, 16f, 4.5f, fillPaint)
            }

            return IconCompat.createWithBitmap(bitmap)
        }

        /**
         * Renders a full-color rounded-square notification badge showing a battery icon colored
         * smoothly from Green (100%) to Red (0%) with the remaining percentage number next to it.
         */
        private fun createLargeSocBitmap(levelPercent: Int, isCharging: Boolean): Bitmap {
            val level = levelPercent.coerceIn(0, 100)
            val socColor = socColorForLevel(level)
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // Deep dark rounded-square surface for crisp contrast on both Light & Dark Android shades
            val bgRect = RectF(3f, 3f, size - 3f, size - 3f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 20, 26)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, bgPaint)

            // Subtle State-of-Charge tinted glow & border
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(34, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, glowPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            canvas.drawRoundRect(bgRect, 28f, 28f, borderPaint)

            // Left: Color-coded vertical battery icon (x: 16..46, y: 26..102)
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

            val socColor = socColorForLevel(levelPercent)
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(createStatusBarIcon(levelPercent, isCharging))
                .setLargeIcon(createLargeSocBitmap(levelPercent, isCharging))
                .setColor(socColor)
                .setContentTitle(title)
                .setContentText(summary)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPending)

            if (!expandedText.isNullOrBlank()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            }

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

            return builder.build()
        }
    }
}
