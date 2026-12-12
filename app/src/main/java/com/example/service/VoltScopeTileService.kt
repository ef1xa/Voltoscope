package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.data.TelemetryPreferences
import com.example.telemetry.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * Live Quick Settings Tile showing real-time battery %, mA, W, and °C,
 * and letting users toggle VoltScope's pinned live notification with one tap.
 */
@RequiresApi(Build.VERSION_CODES.N)
class VoltScopeTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val currentlyRunning = BatteryMonitorService.isRunning.value
        val nextEnabled = !currentlyRunning
        val ctx = applicationContext
        tileScope.launch {
            runCatching {
                val prefs = TelemetryPreferences(ctx)
                prefs.setNativeNotificationEnabled(nextEnabled)
                prefs.setKeepAliveBackground(nextEnabled)
            }
        }
        if (nextEnabled) {
            AppLogger.info("QSTile", "Enabled live battery monitor from Quick Settings tile")
            runCatching { BatteryMonitorService.start(ctx) }
        } else {
            AppLogger.info("QSTile", "Stopped live battery monitor from Quick Settings tile")
            runCatching { BatteryMonitorService.stop(ctx) }
        }
        refreshTileState(overrideActive = nextEnabled)
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun refreshTileState(overrideActive: Boolean? = null) {
        val tile = qsTile ?: return
        val ctx = applicationContext
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val intent = runCatching {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = intent?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0 && s > 0) ((l * 100f) / s).toInt().coerceIn(0, 100) else -1
        }?.takeIf { it >= 0 } ?: runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
        }.getOrDefault(0).coerceIn(0, 100)

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged > 0

        val rawCurrent = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        }.getOrDefault(0)
        val absMa = if (abs(rawCurrent) >= 25_000) abs(rawCurrent) / 1000.0 else abs(rawCurrent).toDouble()
        val signedMa = if (isCharging) absMa else -absMa
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

        val active = overrideActive ?: BatteryMonitorService.isRunning.value
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = String.format(Locale.US, "VoltScope %d%%", level)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val sign = if (signedMa > 0.5) "+" else ""
            tile.subtitle = String.format(Locale.US, "%s%.0f mA · %.1f°C", sign, signedMa, tempC)
        }
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(
                        context.applicationContext,
                        ComponentName(context.applicationContext, VoltScopeTileService::class.java)
                    )
                }
            }
        }
    }
}
