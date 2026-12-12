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
 * Handles both device shutdown/restart (flushing active session checkpoints & samples to disk)
 * and device boot/APK update (automatically restoring VoltScope's background monitor,
 * active session state, pinned notification, and root charge-limit protection).
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext

        val isShutdownAction = action == Intent.ACTION_SHUTDOWN ||
            action == ACTION_QUICKBOOT_POWEROFF ||
            action == ACTION_HTC_QUICKBOOT_POWEROFF

        if (isShutdownAction) {
            val repo = TelemetryRepository.getInstance(appContext)
            // Synchronous commit immediately before the OS halts processes
            repo.flushActiveSessionCheckpointSync()
            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    repo.flushSessionAndSampleForShutdown("device restart/shutdown")
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }

        val isBootOrUpdateAction = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON ||
            action == ACTION_HTC_QUICKBOOT_POWERON
        if (!isBootOrUpdateAction) return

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
                    // Even if background monitor auto-start is off, run one lightweight sample
                    // so any pre-restart session whose charging state changed is archived safely
                    runCatching {
                        repo.captureAndPersistSample(useRoot = false, settings = settings, persistSample = true)
                    }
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
        private const val ACTION_QUICKBOOT_POWEROFF = "android.intent.action.QUICKBOOT_POWEROFF"
        private const val ACTION_HTC_QUICKBOOT_POWEROFF = "com.htc.intent.action.QUICKBOOT_POWEROFF"
    }
}
