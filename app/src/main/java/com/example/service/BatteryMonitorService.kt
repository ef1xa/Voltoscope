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
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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

        val initialNotification = buildNotification(
            context = this,
            title = getString(R.string.monitor_notification_title),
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
         * Posts or updates a native Android status-bar notification with basic live battery info
         * (used when native notifications are enabled independently or in demo mode).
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

        private fun buildNotification(
            context: Context,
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

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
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
