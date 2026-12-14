package com.example.telemetry

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AlertFeedbackMode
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
 * Evaluates live battery telemetry against thermal, high-drain, smart battery milestones
 * (charge target, 100% full, low battery), and charger unplug events with custom chime/haptic feedback.
 */
object AlertMonitor {
    private const val ALERT_CHANNEL_ID = "voltscope_alerts_channel_v2"
    private const val LEGACY_ALERT_CHANNEL_ID = "voltscope_alerts_channel"
    private const val COOLDOWN_MS = 5L * 60L * 1000L // 5 minutes for continuous threshold alerts

    private val lastTriggeredByType = ConcurrentHashMap<AlertType, Long>()
    private val triggeredInCycle = ConcurrentHashMap.newKeySet<AlertType>()

    @Volatile
    private var lastPluggedState: Boolean? = null

    private val _alertHistory = MutableStateFlow<List<TelemetryAlertEvent>>(emptyList())
    val alertHistory: StateFlow<List<TelemetryAlertEvent>> = _alertHistory.asStateFlow()

    fun evaluate(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings
    ) {
        val isPluggedNow = snapshot.isCharging || snapshot.pluggedSource != "Battery"
        val prevPlugged = lastPluggedState
        lastPluggedState = isPluggedNow

        // Reset per-cycle milestone latches cleanly across charge/discharge transitions
        if (prevPlugged != null && prevPlugged != isPluggedNow) {
            if (isPluggedNow) {
                triggeredInCycle.remove(AlertType.LOW_BATTERY)
                triggeredInCycle.remove(AlertType.CHARGER_UNPLUGGED)
            } else {
                triggeredInCycle.remove(AlertType.CHARGE_TARGET)
                triggeredInCycle.remove(AlertType.FULL_CHARGE)
            }
        }

        if (!settings.alertsEnabled) return
        val now = snapshot.timestampMs

        // Detect Charger Unplugged transition (also catches loose cables or power loss)
        if (prevPlugged == true && !isPluggedNow) {
            evaluateUnplugAlert(context, snapshot, settings, now)
        }

        // Hysteresis re-arm for percentage milestones when user moves >= 3% away from threshold
        if (isPluggedNow && snapshot.levelPercent <= settings.chargeTargetPercent - 3) {
            triggeredInCycle.remove(AlertType.CHARGE_TARGET)
        }
        if (isPluggedNow && snapshot.levelPercent <= 97) {
            triggeredInCycle.remove(AlertType.FULL_CHARGE)
        }
        if (!isPluggedNow && snapshot.levelPercent >= settings.lowBatteryThresholdPercent + 3) {
            triggeredInCycle.remove(AlertType.LOW_BATTERY)
        }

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
        val dischargeMa = if (!isPluggedNow) abs(snapshot.currentMa) else 0.0
        if (settings.highDrainAlertEnabled && !isPluggedNow && dischargeMa >= settings.highDrainThresholdMa) {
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

        // 3. Charge Target Milestone (fires once per charge session)
        if (settings.chargeTargetEnabled && isPluggedNow &&
            snapshot.levelPercent >= settings.chargeTargetPercent &&
            settings.chargeTargetPercent < 100 &&
            triggeredInCycle.add(AlertType.CHARGE_TARGET)
        ) {
            dispatchAlert(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.CHARGE_TARGET,
                now = now,
                notificationId = 5103,
                title = "Charge Target Reached (${snapshot.levelPercent}%)",
                message = "Reached your ${settings.chargeTargetPercent}% unplug target (${String.format(Locale.US, "%.3f V", snapshot.volts)}). Unplug now to reduce cell wear.",
                isCritical = false
            )
        }

        // 4. Full Charge (100%) Milestone (fires once per charge session)
        val isFullNow = snapshot.levelPercent >= 100 || snapshot.statusLabel.equals("Full", ignoreCase = true)
        if (settings.fullChargeAlertEnabled && isPluggedNow && isFullNow &&
            triggeredInCycle.add(AlertType.FULL_CHARGE)
        ) {
            dispatchAlert(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.FULL_CHARGE,
                now = now,
                notificationId = 5104,
                title = "Battery Fully Charged (100%)",
                message = "Charging complete (${String.format(Locale.US, "%.3f V · %.1f°C", snapshot.volts, snapshot.temperatureC)}). Ready to unplug.",
                isCritical = false
            )
        }

        // 5. Low Battery Milestone (fires once per discharge session)
        if (settings.lowBatteryAlertEnabled && !isPluggedNow &&
            snapshot.levelPercent <= settings.lowBatteryThresholdPercent &&
            triggeredInCycle.add(AlertType.LOW_BATTERY)
        ) {
            dispatchAlert(
                context = context,
                snapshot = snapshot,
                settings = settings,
                type = AlertType.LOW_BATTERY,
                now = now,
                notificationId = 5105,
                title = "Low Battery (${snapshot.levelPercent}%)",
                message = "Battery reached your ${settings.lowBatteryThresholdPercent}% low milestone (${String.format(Locale.US, "%.3f V", snapshot.volts)}). Plug in soon.",
                isCritical = snapshot.levelPercent <= 10
            )
        }
    }

    /**
     * Triggered directly on ACTION_POWER_DISCONNECTED broadcast so loose-cable/power-loss
     * unplug alerts fire immediately even when screen is off.
     */
    fun onPowerDisconnectedBroadcast(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings
    ) {
        val wasPlugged = lastPluggedState ?: true
        lastPluggedState = false
        triggeredInCycle.remove(AlertType.CHARGE_TARGET)
        triggeredInCycle.remove(AlertType.FULL_CHARGE)
        if (settings.alertsEnabled && wasPlugged) {
            evaluateUnplugAlert(context, snapshot, settings, System.currentTimeMillis())
        }
    }

    private fun evaluateUnplugAlert(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings,
        now: Long
    ) {
        if (!settings.unplugAlertEnabled) return
        if (!triggeredInCycle.add(AlertType.CHARGER_UNPLUGGED)) return

        val expectedTarget = when {
            settings.chargeTargetEnabled -> settings.chargeTargetPercent
            settings.rootChargeLimitEnabled -> settings.rootChargeLimitPercent
            else -> 95
        }
        val unpluggedEarly = snapshot.levelPercent < expectedTarget
        if (settings.unplugAlertOnlyBelowTarget && !unpluggedEarly) return

        val title = if (unpluggedEarly) {
            "Charger Unplugged Early (${snapshot.levelPercent}%)"
        } else {
            "Charger Disconnected (${snapshot.levelPercent}%)"
        }
        val message = if (unpluggedEarly) {
            "Power lost before reaching $expectedTarget% (${String.format(Locale.US, "%.3f V", snapshot.volts)}). Check cable or adapter."
        } else {
            "Charger unplugged at ${snapshot.levelPercent}% (${String.format(Locale.US, "%.3f V", snapshot.volts)})."
        }

        dispatchAlert(
            context = context,
            snapshot = snapshot,
            settings = settings,
            type = AlertType.CHARGER_UNPLUGGED,
            now = now,
            notificationId = 5106,
            title = title,
            message = message,
            isCritical = unpluggedEarly
        )
    }

    /**
     * Plays the configured chime/vibration feedback and posts a preview alert so users can test settings.
     */
    fun triggerTestFeedback(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings
    ) {
        val now = System.currentTimeMillis()
        dispatchAlert(
            context = context,
            snapshot = snapshot,
            settings = settings,
            type = AlertType.CHARGE_TARGET,
            now = now,
            notificationId = 5109,
            title = "VoltScope Milestone Test (${snapshot.levelPercent}%)",
            message = "Previewing ${settings.alertFeedbackMode.label} alert feedback.",
            isCritical = false,
            bypassQuietCheck = false
        )
    }

    fun clearAlerts() {
        _alertHistory.value = emptyList()
        lastTriggeredByType.clear()
        triggeredInCycle.clear()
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
        dispatchAlert(
            context = context,
            snapshot = snapshot,
            settings = settings,
            type = type,
            now = now,
            notificationId = notificationId,
            title = title,
            message = message,
            isCritical = isCritical
        )
    }

    private fun dispatchAlert(
        context: Context,
        snapshot: BatterySnapshot,
        settings: TelemetrySettings,
        type: AlertType,
        now: Long,
        notificationId: Int,
        title: String,
        message: String,
        isCritical: Boolean,
        bypassQuietCheck: Boolean = false
    ) {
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
        triggerFeedback(context, type, settings, bypassQuietCheck)
        postNotification(
            context = context,
            snapshot = snapshot,
            notificationId = notificationId,
            title = title,
            message = message,
            fontSizeSp = settings.notificationFontSizeSp
        )
    }

    private fun triggerFeedback(
        context: Context,
        type: AlertType,
        settings: TelemetrySettings,
        bypassQuietCheck: Boolean
    ) {
        val mode = settings.alertFeedbackMode
        if (mode == AlertFeedbackMode.SILENT) return

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val ringerMode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        val dndActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null) {
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } else {
            false
        }

        if (!bypassQuietCheck && settings.respectQuietDnd && (dndActive || ringerMode == AudioManager.RINGER_MODE_SILENT)) {
            return
        }

        val allowSound = (mode == AlertFeedbackMode.SOUND_AND_VIBRATE || mode == AlertFeedbackMode.SOUND_ONLY) &&
            (!settings.respectQuietDnd || ringerMode == AudioManager.RINGER_MODE_NORMAL)
        val allowVibrate = mode == AlertFeedbackMode.SOUND_AND_VIBRATE || mode == AlertFeedbackMode.VIBRATE_ONLY

        if (allowVibrate) {
            playHapticPattern(context, type)
        }
        if (allowSound) {
            playGentleChime(context)
        }
    }

    private fun playHapticPattern(context: Context, type: AlertType) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vibrator.hasVibrator()) return

            val timings: LongArray = when (type) {
                AlertType.CHARGE_TARGET, AlertType.FULL_CHARGE -> longArrayOf(0, 85, 85, 130)
                AlertType.LOW_BATTERY -> longArrayOf(0, 110, 75, 110, 75, 150)
                AlertType.CHARGER_UNPLUGGED -> longArrayOf(0, 170, 80, 95, 80, 170)
                AlertType.THERMAL, AlertType.HIGH_DRAIN -> longArrayOf(0, 200, 95, 200)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amplitudes = IntArray(timings.size) { index ->
                    if (index % 2 == 0) 0 else VibrationEffect.DEFAULT_AMPLITUDE
                }
                val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        }
    }

    private fun playGentleChime(context: Context) {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                ringtone.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            ringtone.play()
        }
    }

    private fun postNotification(
        context: Context,
        snapshot: BatterySnapshot,
        notificationId: Int,
        title: String,
        message: String,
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
            runCatching { nm.deleteNotificationChannel(LEGACY_ALERT_CHANNEL_ID) }
            val channel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Battery Milestones & Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Heads-up alerts for battery milestones, charger unplug events, heat, and drain."
                // Sound & custom vibration patterns are managed directly by AlertMonitor according to user mode
                setSound(null, null)
                enableVibration(false)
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

        val socColor = BatteryMonitorService.socColorForLevel(snapshot.levelPercent)
        val cardBgRes = BatteryMonitorService.cardBackgroundForLevel(snapshot.levelPercent)
        val socPillBitmap = BatteryMonitorService.createSocPillBitmap(snapshot.levelPercent, snapshot.isCharging)
        val bodySp = fontSizeSp.coerceIn(10, 20).toFloat()
        val headerSp = (bodySp + 0.5f).coerceAtMost(20.5f)

        val alertViews = RemoteViews(context.packageName, R.layout.notification_battery_alert).apply {
            setInt(R.id.alert_card_root, "setBackgroundResource", cardBgRes)
            setImageViewBitmap(R.id.alert_soc_pill_img, socPillBitmap)

            setTextViewText(R.id.alert_title, title)
            setTextViewTextSize(R.id.alert_title, TypedValue.COMPLEX_UNIT_SP, headerSp)

            setTextViewText(R.id.alert_message, message)
            setTextViewTextSize(R.id.alert_message, TypedValue.COMPLEX_UNIT_SP, bodySp)
        }

        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(BatteryMonitorService.createStatusBarIcon(snapshot.levelPercent, snapshot.isCharging))
            .setColor(socColor)
            .setStyle(null)
            .setCustomContentView(alertViews)
            .setCustomBigContentView(alertViews)
            .setCustomHeadsUpContentView(alertViews)
            .setSortKey("0001")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        nm.notify(notificationId, notification)
    }
}
