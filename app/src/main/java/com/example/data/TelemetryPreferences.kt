package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.telemetryDataStore by preferencesDataStore(name = "voltscope_prefs")

enum class AppThemeMode(val label: String) {
    SYSTEM("Follow system"),
    LIGHT("Light"),
    DARK("Dark");

    companion object {
        fun fromStored(value: String?): AppThemeMode =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

enum class AppPopularTheme(val label: String, val tagline: String) {
    AMOLED_MIDNIGHT("AMOLED Midnight", "True black OLED & crisp silver"),
    CATPPUCCIN("Catppuccin", "Mocha & Latte warm pastels"),
    NORD("Nord Frost", "Arctic polar slate & frost cyan"),
    DRACULA("Dracula", "Deep slate with neon violet"),
    MATERIAL_YOU("Material You", "Dynamic wallpaper color palette");

    companion object {
        fun fromStored(value: String?): AppPopularTheme =
            entries.firstOrNull { it.name == value } ?: AMOLED_MIDNIGHT
    }
}

enum class AppFontType(val label: String, val description: String) {
    GEOMETRIC("Space Grotesk", "Modern geometric headings"),
    CLEAN("Inter", "Clean uniform sans-serif"),
    TECHNICAL("JetBrains Mono", "Precision monospace readout"),
    SYSTEM("System", "Default Android font");

    companion object {
        fun fromStored(value: String?): AppFontType =
            entries.firstOrNull { it.name == value } ?: GEOMETRIC
    }
}

enum class AppAccentPreset(val label: String) {
    PERIWINKLE("Theme"),
    MINT("Mint"),
    SKY("Sky"),
    CORAL("Coral"),
    AMBER("Amber"),
    VIOLET("Violet"),
    ROSE("Rose"),
    TEAL("Teal");

    companion object {
        fun fromStored(value: String?): AppAccentPreset =
            entries.firstOrNull { it.name == value } ?: PERIWINKLE
    }
}

enum class AppCardCornerStyle(val label: String, val mediumDp: Int, val smallDp: Int, val largeDp: Int) {
    SHARP("Compact", 12, 8, 16),
    ROUNDED("Rounded", 24, 12, 28),
    SOFT("Soft", 32, 16, 36);

    companion object {
        fun fromStored(value: String?): AppCardCornerStyle =
            entries.firstOrNull { it.name == value } ?: ROUNDED
    }
}

enum class AppSurfaceStyle(val label: String) {
    OUTLINED("Outlined"),
    FILLED("Filled"),
    ELEVATED("Elevated");

    companion object {
        fun fromStored(value: String?): AppSurfaceStyle =
            entries.firstOrNull { it.name == value } ?: OUTLINED
    }
}

enum class AlertFeedbackMode(val label: String) {
    SOUND_AND_VIBRATE("Chime + Vibrate"),
    VIBRATE_ONLY("Vibrate Only"),
    SOUND_ONLY("Chime Only"),
    SILENT("Silent");

    companion object {
        fun fromStored(value: String?): AlertFeedbackMode =
            entries.firstOrNull { it.name == value } ?: SOUND_AND_VIBRATE
    }
}

data class TelemetrySettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val popularTheme: AppPopularTheme = AppPopularTheme.AMOLED_MIDNIGHT,
    val fontType: AppFontType = AppFontType.GEOMETRIC,
    val accentPreset: AppAccentPreset = AppAccentPreset.PERIWINKLE,
    val cardCornerStyle: AppCardCornerStyle = AppCardCornerStyle.ROUNDED,
    val surfaceStyle: AppSurfaceStyle = AppSurfaceStyle.OUTLINED,
    val amoledPureBlack: Boolean = false,
    val appFontScale: Float = 1.0f,
    val notificationFontSizeSp: Int = 13,
    val keepAliveBackground: Boolean = false,
    val startOnBoot: Boolean = true,
    val nativeNotificationEnabled: Boolean = false,
    val lockscreenNotificationEnabled: Boolean = true,
    val notificationUpdateIntervalMs: Long = 1_000L,
    val notifShowElectrical: Boolean = true,
    val notifShowTempVoltage: Boolean = true,
    val notifShowEta: Boolean = true,
    val samplingIntervalMs: Long = 5000L,
    val preferRootProbes: Boolean = true,
    val showSystemApps: Boolean = false,
    val alertsEnabled: Boolean = true,
    val thermalThresholdC: Double = 42.0,
    val highDrainAlertEnabled: Boolean = true,
    val highDrainThresholdMa: Double = 1200.0,
    val chargeTargetEnabled: Boolean = false,
    val chargeTargetPercent: Int = 80,
    val fullChargeAlertEnabled: Boolean = true,
    val lowBatteryAlertEnabled: Boolean = true,
    val lowBatteryThresholdPercent: Int = 15,
    val unplugAlertEnabled: Boolean = false,
    val unplugAlertOnlyBelowTarget: Boolean = true,
    val alertFeedbackMode: AlertFeedbackMode = AlertFeedbackMode.SOUND_AND_VIBRATE,
    val respectQuietDnd: Boolean = true,
    val rootChargeLimitEnabled: Boolean = false,
    val rootChargeLimitPercent: Int = 80,
    val rootThermalChargePauseEnabled: Boolean = true,
    val rootThermalPauseTempC: Double = 42.0,
    val manualChargePause: Boolean = false,
    val appLoggerEnabled: Boolean = true,
    val lastUnpluggedAtMs: Long = 0L
)

class TelemetryPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
        val POPULAR_THEME = stringPreferencesKey("app_popular_theme")
        val FONT_TYPE = stringPreferencesKey("app_font_type")
        val ACCENT_PRESET = stringPreferencesKey("app_accent_preset")
        val CARD_CORNER_STYLE = stringPreferencesKey("app_card_corner_style")
        val SURFACE_STYLE = stringPreferencesKey("app_surface_style")
        val AMOLED_PURE_BLACK = booleanPreferencesKey("amoled_pure_black")
        val APP_FONT_SCALE = floatPreferencesKey("app_font_scale")
        val NOTIFICATION_FONT_SIZE_SP = intPreferencesKey("notification_font_size_sp")
        val KEEP_ALIVE_BG = booleanPreferencesKey("keep_alive_background")
        val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        val NATIVE_NOTIF_ENABLED = booleanPreferencesKey("native_notification_enabled")
        val LOCKSCREEN_NOTIF_ENABLED = booleanPreferencesKey("lockscreen_notification_enabled")
        val NOTIF_UPDATE_INTERVAL_MS = longPreferencesKey("notif_update_interval_ms_v2")
        val NOTIF_SHOW_ELECTRICAL = booleanPreferencesKey("notif_show_electrical")
        val NOTIF_SHOW_TEMP_VOLTAGE = booleanPreferencesKey("notif_show_temp_voltage")
        val NOTIF_SHOW_ETA = booleanPreferencesKey("notif_show_eta")
        val SAMPLING_INTERVAL_MS = longPreferencesKey("sampling_interval_ms")
        val PREFER_ROOT_PROBES = booleanPreferencesKey("prefer_root_probes")
        val SHOW_SYSTEM_APPS = booleanPreferencesKey("show_system_apps")
        val ALERTS_ENABLED = booleanPreferencesKey("alerts_enabled")
        val THERMAL_THRESHOLD_C = doublePreferencesKey("thermal_threshold_c")
        val HIGH_DRAIN_ALERT_ENABLED = booleanPreferencesKey("high_drain_alert_enabled")
        val HIGH_DRAIN_THRESHOLD_MA = doublePreferencesKey("high_drain_threshold_ma")
        val CHARGE_TARGET_ENABLED = booleanPreferencesKey("charge_target_enabled")
        val CHARGE_TARGET_PERCENT = intPreferencesKey("charge_target_percent")
        val FULL_CHARGE_ALERT_ENABLED = booleanPreferencesKey("full_charge_alert_enabled")
        val LOW_BATTERY_ALERT_ENABLED = booleanPreferencesKey("low_battery_alert_enabled")
        val LOW_BATTERY_THRESHOLD_PERCENT = intPreferencesKey("low_battery_threshold_percent")
        val UNPLUG_ALERT_ENABLED = booleanPreferencesKey("unplug_alert_enabled")
        val UNPLUG_ALERT_ONLY_BELOW_TARGET = booleanPreferencesKey("unplug_alert_only_below_target")
        val ALERT_FEEDBACK_MODE = stringPreferencesKey("alert_feedback_mode")
        val RESPECT_QUIET_DND = booleanPreferencesKey("respect_quiet_dnd")
        val ROOT_CHARGE_LIMIT_ENABLED = booleanPreferencesKey("root_charge_limit_enabled")
        val ROOT_CHARGE_LIMIT_PERCENT = intPreferencesKey("root_charge_limit_percent")
        val ROOT_THERMAL_CHARGE_PAUSE_ENABLED = booleanPreferencesKey("root_thermal_charge_pause_enabled")
        val ROOT_THERMAL_PAUSE_TEMP_C = doublePreferencesKey("root_thermal_pause_temp_c")
        val MANUAL_CHARGE_PAUSE = booleanPreferencesKey("manual_charge_pause")
        val APP_LOGGER_ENABLED = booleanPreferencesKey("app_logger_enabled")
        val LAST_UNPLUGGED_AT_MS = longPreferencesKey("last_unplugged_at_ms")
    }

    val settingsFlow: Flow<TelemetrySettings> = context.telemetryDataStore.data.map { prefs ->
        TelemetrySettings(
            themeMode = AppThemeMode.fromStored(prefs[Keys.THEME_MODE]),
            popularTheme = AppPopularTheme.fromStored(prefs[Keys.POPULAR_THEME]),
            fontType = AppFontType.fromStored(prefs[Keys.FONT_TYPE]),
            accentPreset = AppAccentPreset.fromStored(prefs[Keys.ACCENT_PRESET]),
            cardCornerStyle = AppCardCornerStyle.fromStored(prefs[Keys.CARD_CORNER_STYLE]),
            surfaceStyle = AppSurfaceStyle.fromStored(prefs[Keys.SURFACE_STYLE]),
            amoledPureBlack = prefs[Keys.AMOLED_PURE_BLACK] ?: false,
            appFontScale = (prefs[Keys.APP_FONT_SCALE] ?: 1.0f).coerceIn(0.75f, 1.35f),
            notificationFontSizeSp = (prefs[Keys.NOTIFICATION_FONT_SIZE_SP] ?: 13).coerceIn(10, 20),
            keepAliveBackground = prefs[Keys.KEEP_ALIVE_BG] ?: false,
            startOnBoot = prefs[Keys.START_ON_BOOT] ?: true,
            nativeNotificationEnabled = prefs[Keys.NATIVE_NOTIF_ENABLED] ?: false,
            lockscreenNotificationEnabled = prefs[Keys.LOCKSCREEN_NOTIF_ENABLED] ?: true,
            notificationUpdateIntervalMs = (prefs[Keys.NOTIF_UPDATE_INTERVAL_MS] ?: 1_000L).coerceIn(1_000L, 60_000L),
            notifShowElectrical = prefs[Keys.NOTIF_SHOW_ELECTRICAL] ?: true,
            notifShowTempVoltage = prefs[Keys.NOTIF_SHOW_TEMP_VOLTAGE] ?: true,
            notifShowEta = prefs[Keys.NOTIF_SHOW_ETA] ?: true,
            samplingIntervalMs = prefs[Keys.SAMPLING_INTERVAL_MS] ?: 5000L,
            preferRootProbes = prefs[Keys.PREFER_ROOT_PROBES] ?: true,
            showSystemApps = prefs[Keys.SHOW_SYSTEM_APPS] ?: false,
            alertsEnabled = prefs[Keys.ALERTS_ENABLED] ?: true,
            thermalThresholdC = prefs[Keys.THERMAL_THRESHOLD_C] ?: 42.0,
            highDrainAlertEnabled = prefs[Keys.HIGH_DRAIN_ALERT_ENABLED] ?: true,
            highDrainThresholdMa = prefs[Keys.HIGH_DRAIN_THRESHOLD_MA] ?: 1200.0,
            chargeTargetEnabled = prefs[Keys.CHARGE_TARGET_ENABLED] ?: false,
            chargeTargetPercent = prefs[Keys.CHARGE_TARGET_PERCENT] ?: 80,
            fullChargeAlertEnabled = prefs[Keys.FULL_CHARGE_ALERT_ENABLED] ?: true,
            lowBatteryAlertEnabled = prefs[Keys.LOW_BATTERY_ALERT_ENABLED] ?: true,
            lowBatteryThresholdPercent = (prefs[Keys.LOW_BATTERY_THRESHOLD_PERCENT] ?: 15).coerceIn(5, 35),
            unplugAlertEnabled = prefs[Keys.UNPLUG_ALERT_ENABLED] ?: false,
            unplugAlertOnlyBelowTarget = prefs[Keys.UNPLUG_ALERT_ONLY_BELOW_TARGET] ?: true,
            alertFeedbackMode = AlertFeedbackMode.fromStored(prefs[Keys.ALERT_FEEDBACK_MODE]),
            respectQuietDnd = prefs[Keys.RESPECT_QUIET_DND] ?: true,
            rootChargeLimitEnabled = prefs[Keys.ROOT_CHARGE_LIMIT_ENABLED] ?: false,
            rootChargeLimitPercent = (prefs[Keys.ROOT_CHARGE_LIMIT_PERCENT] ?: 80).coerceIn(50, 95),
            rootThermalChargePauseEnabled = prefs[Keys.ROOT_THERMAL_CHARGE_PAUSE_ENABLED] ?: true,
            rootThermalPauseTempC = (prefs[Keys.ROOT_THERMAL_PAUSE_TEMP_C] ?: 42.0).coerceIn(36.0, 48.0),
            manualChargePause = prefs[Keys.MANUAL_CHARGE_PAUSE] ?: false,
            appLoggerEnabled = prefs[Keys.APP_LOGGER_ENABLED] ?: true,
            lastUnpluggedAtMs = prefs[Keys.LAST_UNPLUGGED_AT_MS] ?: 0L
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.telemetryDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setPopularTheme(theme: AppPopularTheme) {
        context.telemetryDataStore.edit { it[Keys.POPULAR_THEME] = theme.name }
    }

    suspend fun setFontType(font: AppFontType) {
        context.telemetryDataStore.edit { it[Keys.FONT_TYPE] = font.name }
    }

    suspend fun setAccentPreset(preset: AppAccentPreset) {
        context.telemetryDataStore.edit { it[Keys.ACCENT_PRESET] = preset.name }
    }

    suspend fun setCardCornerStyle(style: AppCardCornerStyle) {
        context.telemetryDataStore.edit { it[Keys.CARD_CORNER_STYLE] = style.name }
    }

    suspend fun setSurfaceStyle(style: AppSurfaceStyle) {
        context.telemetryDataStore.edit { it[Keys.SURFACE_STYLE] = style.name }
    }

    suspend fun setAmoledPureBlack(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.AMOLED_PURE_BLACK] = enabled }
    }

    suspend fun setAppFontScale(scale: Float) {
        context.telemetryDataStore.edit { it[Keys.APP_FONT_SCALE] = scale.coerceIn(0.75f, 1.35f) }
    }

    suspend fun setNotificationFontSizeSp(sizeSp: Int) {
        context.telemetryDataStore.edit { it[Keys.NOTIFICATION_FONT_SIZE_SP] = sizeSp.coerceIn(10, 20) }
    }

    suspend fun setKeepAliveBackground(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.KEEP_ALIVE_BG] = enabled }
    }

    suspend fun setStartOnBoot(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.START_ON_BOOT] = enabled }
    }

    suspend fun setNativeNotificationEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.NATIVE_NOTIF_ENABLED] = enabled }
    }

    suspend fun setLockscreenNotificationEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.LOCKSCREEN_NOTIF_ENABLED] = enabled }
    }

    suspend fun setNotificationUpdateInterval(intervalMs: Long) {
        context.telemetryDataStore.edit { it[Keys.NOTIF_UPDATE_INTERVAL_MS] = intervalMs.coerceIn(1_000L, 60_000L) }
    }

    suspend fun setNotifShowElectrical(show: Boolean) {
        context.telemetryDataStore.edit { it[Keys.NOTIF_SHOW_ELECTRICAL] = show }
    }

    suspend fun setNotifShowTempVoltage(show: Boolean) {
        context.telemetryDataStore.edit { it[Keys.NOTIF_SHOW_TEMP_VOLTAGE] = show }
    }

    suspend fun setNotifShowEta(show: Boolean) {
        context.telemetryDataStore.edit { it[Keys.NOTIF_SHOW_ETA] = show }
    }

    suspend fun setSamplingInterval(intervalMs: Long) {
        context.telemetryDataStore.edit { it[Keys.SAMPLING_INTERVAL_MS] = intervalMs.coerceIn(1000L, 10_000L) }
    }

    suspend fun setPreferRootProbes(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.PREFER_ROOT_PROBES] = enabled }
    }

    suspend fun setShowSystemApps(show: Boolean) {
        context.telemetryDataStore.edit { it[Keys.SHOW_SYSTEM_APPS] = show }
    }

    suspend fun setAlertsEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.ALERTS_ENABLED] = enabled }
    }

    suspend fun setThermalThresholdC(tempC: Double) {
        context.telemetryDataStore.edit { it[Keys.THERMAL_THRESHOLD_C] = tempC.coerceIn(34.0, 55.0) }
    }

    suspend fun setHighDrainAlertEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.HIGH_DRAIN_ALERT_ENABLED] = enabled }
    }

    suspend fun setHighDrainThresholdMa(drainMa: Double) {
        context.telemetryDataStore.edit { it[Keys.HIGH_DRAIN_THRESHOLD_MA] = drainMa.coerceIn(300.0, 8000.0) }
    }

    suspend fun setChargeTargetEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.CHARGE_TARGET_ENABLED] = enabled }
    }

    suspend fun setChargeTargetPercent(percent: Int) {
        context.telemetryDataStore.edit { it[Keys.CHARGE_TARGET_PERCENT] = percent.coerceIn(50, 100) }
    }

    suspend fun setFullChargeAlertEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.FULL_CHARGE_ALERT_ENABLED] = enabled }
    }

    suspend fun setLowBatteryAlertEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.LOW_BATTERY_ALERT_ENABLED] = enabled }
    }

    suspend fun setLowBatteryThresholdPercent(percent: Int) {
        context.telemetryDataStore.edit { it[Keys.LOW_BATTERY_THRESHOLD_PERCENT] = percent.coerceIn(5, 35) }
    }

    suspend fun setUnplugAlertEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.UNPLUG_ALERT_ENABLED] = enabled }
    }

    suspend fun setUnplugAlertOnlyBelowTarget(onlyBelow: Boolean) {
        context.telemetryDataStore.edit { it[Keys.UNPLUG_ALERT_ONLY_BELOW_TARGET] = onlyBelow }
    }

    suspend fun setAlertFeedbackMode(mode: AlertFeedbackMode) {
        context.telemetryDataStore.edit { it[Keys.ALERT_FEEDBACK_MODE] = mode.name }
    }

    suspend fun setRespectQuietDnd(respect: Boolean) {
        context.telemetryDataStore.edit { it[Keys.RESPECT_QUIET_DND] = respect }
    }

    suspend fun setRootChargeLimitEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.ROOT_CHARGE_LIMIT_ENABLED] = enabled }
    }

    suspend fun setRootChargeLimitPercent(percent: Int) {
        context.telemetryDataStore.edit { it[Keys.ROOT_CHARGE_LIMIT_PERCENT] = percent.coerceIn(50, 95) }
    }

    suspend fun setRootThermalChargePauseEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.ROOT_THERMAL_CHARGE_PAUSE_ENABLED] = enabled }
    }

    suspend fun setRootThermalPauseTempC(tempC: Double) {
        context.telemetryDataStore.edit { it[Keys.ROOT_THERMAL_PAUSE_TEMP_C] = tempC.coerceIn(36.0, 48.0) }
    }

    suspend fun setManualChargePause(paused: Boolean) {
        context.telemetryDataStore.edit { it[Keys.MANUAL_CHARGE_PAUSE] = paused }
    }

    suspend fun setAppLoggerEnabled(enabled: Boolean) {
        context.telemetryDataStore.edit { it[Keys.APP_LOGGER_ENABLED] = enabled }
    }

    suspend fun setLastUnpluggedAtMs(timestampMs: Long) {
        context.telemetryDataStore.edit { it[Keys.LAST_UNPLUGGED_AT_MS] = timestampMs }
    }
}
