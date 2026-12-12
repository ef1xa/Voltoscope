package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.TelemetryRepository
import com.example.telemetry.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Automatically restores VoltScope's background monitor, pinned live notification,
 * and root charge-limit protection after device reboot or in-place APK update.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isSupportedAction = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON ||
            action == ACTION_HTC_QUICKBOOT_POWERON
        if (!isSupportedAction) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        val reason = if (action == Intent.ACTION_MY_PACKAGE_REPLACED) "app update" else "device boot"

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repo = TelemetryRepository.getInstance(appContext)
                val settings = repo.preferences.settingsFlow.first()
                AppLogger.setEnabled(settings.appLoggerEnabled)

                val shouldRestoreService = settings.startOnBoot && (
                    settings.keepAliveBackground ||
                        settings.nativeNotificationEnabled ||
                        settings.rootChargeLimitEnabled
                    )

                if (shouldRestoreService) {
                    runCatching {
                        BatteryMonitorService.start(appContext)
                    }.onSuccess {
                        AppLogger.info("Boot", "Auto-started background monitor after $reason")
                    }.onFailure { err ->
                        AppLogger.error("Boot", "Could not start monitor after $reason: ${err.message}")
                    }
                } else {
                    AppLogger.info("Boot", "Skipped auto-start after $reason (startOnBoot=${settings.startOnBoot})")
                }

                runCatching { VoltScopeTileService.requestUpdate(appContext) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
