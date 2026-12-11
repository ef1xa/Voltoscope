package com.example.telemetry

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.data.TelemetrySettings
import com.example.service.BatteryMonitorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Evaluates live battery telemetry against user-configured thermal, high-drain,
 * and charge-target thresholds, posting real Android notifications with cooldown protection.
 */
object AlertMonitor {
    private const val ALERT_CHANNEL_ID = "voltscope_alerts_channel"
    private const val COOLDOWN_MS = 5L * 60L * 1000L // 5 minutes between identical alerts

    private val lastTriggeredByType = ConcurrentHashMap<AlertType, Long>()
    private val _alertHistory = MutableStateFlow<List<TelemetryAlertEvent>>(emptyList())
    val alertHistory: StateFlow<List<TelemetryAlertEvent>> = _alertHistory.asStateFlow()

    fun evaluate(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings
    ) {
        if (!settings.alertsEnabled) return
        val now = snapshot.timestampMs

        // 1. Thermal Limit Alert
        if (snapshot.temperatureC >= settings.thermalThresholdC) {
            triggerIfCooledDown(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.THERMAL,
                now = now,
                notificationId = 5101,
                title = "Battery Thermal Alert (${String.format(Locale.US, "%.1f°C", snapshot.temperatureC)})",
                message = String.format(
                    Locale.US,
                    "Cell temperature exceeded %.1f°C limit while %s (%.2f W, %.3f V).",
                    settings.thermalThresholdC,
                    snapshot.statusLabel.lowercase(Locale.US),
                    snapshot.powerWatts,
                    snapshot.volts
                ),
                isCritical = snapshot.temperatureC >= settings.thermalThresholdC + 4.0
            )
        }

        // 2. High Discharging Drain Alert
        val dischargeMa = if (!snapshot.isCharging) abs(snapshot.currentMa) else 0.0
        if (!snapshot.isCharging && dischargeMa >= settings.highDrainThresholdMa) {
            triggerIfCooledDown(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.HIGH_DRAIN,
                now = now,
                notificationId = 5102,
                title = "High Battery Drain (${String.format(Locale.US, "%.0f mA", dischargeMa)})",
                message = String.format(
                    Locale.US,
                    "Discharge draw %.3f A (%.2f W) exceeded %.0f mA threshold.",
                    abs(snapshot.amps),
                    abs(snapshot.powerWatts),
                    settings.highDrainThresholdMa
                ),
                isCritical = dischargeMa >= settings.highDrainThresholdMa * 1.4
            )
        }

        // 3. Charge Target Reached Alert
        if (settings.chargeTargetEnabled && snapshot.isCharging && snapshot.levelPercent >= settings.chargeTargetPercent) {
            triggerIfCooledDown(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.CHARGE_TARGET,
                now = now,
                notificationId = 5103,
                title = "Charge Target Reached (${snapshot.levelPercent}%)",
                message = "Battery reached your ${settings.chargeTargetPercent}% target (${String.format(Locale.US, "%.3f V", snapshot.volts)}). Unplug to reduce cell wear.",
                isCritical = false
            )
        }
    }

    fun clearAlerts() {
        _alertHistory.value = emptyList()
        lastTriggeredByType.clear()
    }

    private fun triggerIfCooledDown(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings,
        type: AlertType,
        now: Long,
        notificationId: Int,
        title: String,
        message: String,
        isCritical: Boolean
    ) {
        val last = lastTriggeredByType[type] ?: 0L
        if (now - last < COOLDOWN_MS) return
        lastTriggeredByType[type] = now

        val event = TelemetryAlertEvent(
            id = now + notificationId,
            type = type,
            title = title,
            message = message,
            timestampMs = now,
            isCritical = isCritical
        )
        _alertHistory.update { list -> (listOf(event) + list).take(30) }
        AppLogger.warn("Alert", "$title — $message")
        postNotification(
            context = context,
            snapshot = snapshot,
            notificationId = notificationId,
            title = title,
            message = message,
            eventTimestampMs = event.timestampMs,
            fontSizeSp = settings.notificationFontSizeSp
        )
    }

    private fun postNotification(
        context: Context,
        snapshot: BatterySnapshot,
        notificationId: Int,
        title: String,
        message: String,
        eventTimestampMs: Long,
        fontSizeSp: Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Battery & Thermal Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when battery temperature, drain current, or charge target thresholds are reached."
            }
            nm.createNotificationChannel(channel)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val clampedSp = fontSizeSp.coerceIn(10, 20)
        val styledTitle = BatteryMonitorService.buildStyledNotificationText(
            context = context,
            text = title,
            sizeSp = (clampedSp + 0.5f).coerceAtMost(21f),
            bold = true
        )
        val styledMessage = BatteryMonitorService.buildStyledNotificationText(
            context = context,
            text = message,
            sizeSp = clampedSp.toFloat()
        )

        val socColor = BatteryMonitorService.socColorForLevel(snapshot.levelPercent)
        val socBadge = BatteryMonitorService.createLargeSocBitmap(snapshot.levelPercent, snapshot.isCharging)
        val localDeviceUser = Person.Builder()
            .setKey("voltscope_device_owner")
            .setName("Device")
            .build()
        val alertPerson = Person.Builder()
            .setKey("voltscope_alert_$notificationId")
            .setName(styledTitle)
            .setIcon(IconCompat.createWithBitmap(socBadge))
            .setImportant(true)
            .build()
        val style = NotificationCompat.MessagingStyle(localDeviceUser)
            .setGroupConversation(false)
            .setConversationTitle(null)
            .addMessage(styledMessage, eventTimestampMs, alertPerson)

        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(BatteryMonitorService.createStatusBarIcon(snapshot.levelPercent, snapshot.isCharging))
            .setColor(socColor)
            .setContentTitle(styledTitle)
            .setContentText(styledMessage)
            .setStyle(style)
            .setSortKey("0001")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        nm.notify(notificationId, notification)
    }
}
