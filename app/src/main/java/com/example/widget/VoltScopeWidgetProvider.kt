package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.TelemetrySettings
import com.example.service.BatteryMonitorService
import com.example.telemetry.BatterySnapshot

/**
 * Graph-free dark bordered card Home Screen Widget matching VoltScope's notification design.
 * Automatically updates from BatteryMonitorService without polling when screen is off,
 * and supports instant manual refresh via the top-right ↻ button.
 */
class VoltScopeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val snap = BatteryMonitorService.latestSnapshotOrBootstrap(context)
        val settings = BatteryMonitorService.latestSettings()
        val views = buildWidgetViews(context, snap, settings)
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_WIDGET) {
            updateAllWidgets(
                context = context,
                snapshot = BatteryMonitorService.latestSnapshotOrBootstrap(context),
                settings = BatteryMonitorService.latestSettings(),
                force = true
            )
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.example.widget.ACTION_REFRESH_WIDGET"

        @Volatile
        private var lastWidgetUpdateMs: Long = 0L

        fun updateAllWidgets(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings,
            force: Boolean = false
        ) {
            val now = System.currentTimeMillis()
            if (!force && now - lastWidgetUpdateMs < 5_000L) return

            val mgr = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, VoltScopeWidgetProvider::class.java)
            val ids = runCatching { mgr.getAppWidgetIds(component) }.getOrNull() ?: return
            if (ids.isEmpty()) return

            lastWidgetUpdateMs = now
            val views = buildWidgetViews(context, snapshot, settings)
            ids.forEach { id ->
                runCatching { mgr.updateAppWidget(id, views) }
            }
        }

        private fun buildWidgetViews(
            context: Context,
            snapshot: BatterySnapshot,
            settings: TelemetrySettings
        ): RemoteViews {
            val socColor = BatteryMonitorService.socColorForLevel(snapshot.levelPercent)
            val borderColor = Color.argb(175, Color.red(socColor), Color.green(socColor), Color.blue(socColor))
            val socPill = BatteryMonitorService.createSocPillBitmap(snapshot.levelPercent, snapshot.isCharging)
            val display = BatteryMonitorService.formatMetricsDisplay(snapshot, settings)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                101,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val refreshIntent = Intent(context, VoltScopeWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                102,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return RemoteViews(context.packageName, R.layout.widget_voltscope_card).apply {
                setOnClickPendingIntent(R.id.widget_root, openPending)
                setOnClickPendingIntent(R.id.widget_refresh_btn, refreshPending)
                setInt(R.id.widget_card_border, "setColorFilter", borderColor)
                setImageViewBitmap(R.id.widget_soc_pill_img, socPill)

                setTextViewText(R.id.widget_row_now, display.rowNow)
                setTextViewText(R.id.widget_row_rates, display.rowRates)

                setTextViewText(R.id.widget_screen_on_time, display.screenOnTime)
                setTextViewText(R.id.widget_screen_on_pct, display.screenOnPct)
                setTextViewText(R.id.widget_screen_on_mah, display.screenOnMah)

                setTextViewText(R.id.widget_screen_off_time, display.screenOffTime)
                setTextViewText(R.id.widget_screen_off_pct, display.screenOffPct)
                setTextViewText(R.id.widget_screen_off_mah, display.screenOffMah)

                setTextViewText(R.id.widget_deep_sleep_time, display.deepSleepTime)
                setTextViewText(R.id.widget_deep_sleep_pct, display.deepSleepPct)
                setTextViewText(R.id.widget_deep_sleep_mah, display.deepSleepMah)

                setTextViewText(R.id.widget_awake_time, display.awakeTime)
                setTextViewText(R.id.widget_awake_pct, display.awakePct)
                setTextViewText(R.id.widget_awake_mah, display.awakeMah)
            }
        }
    }
}
