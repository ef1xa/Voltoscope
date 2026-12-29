package com.example.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActiveSessionCheckpointStore
import com.example.data.AlertFeedbackMode
import com.example.data.AppAccentPreset
import com.example.data.AppCardCornerStyle
import com.example.data.AppFontType
import com.example.data.AppPopularTheme
import com.example.data.AppSurfaceStyle
import com.example.data.AppThemeMode
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import com.example.data.TelemetryRepository
import com.example.data.TelemetrySettings
import com.example.service.BatteryMonitorService
import com.example.telemetry.AlertMonitor
import com.example.telemetry.AppFilterMode
import com.example.telemetry.AppLogEntry
import com.example.telemetry.AppLogger
import com.example.telemetry.AppSortMode
import com.example.telemetry.AppUsageTelemetry
import com.example.telemetry.BatterySnapshot
import com.example.telemetry.ChargingControlState
import com.example.telemetry.ChargingController
import com.example.telemetry.ChipsetPowerSpec
import com.example.telemetry.DevicePowerSpecProbe
import com.example.telemetry.KernelSnapshot
import com.example.telemetry.RootInfo
import com.example.telemetry.RootState
import com.example.telemetry.SessionFilterMode
import com.example.telemetry.TelemetryAlertEvent
import com.example.telemetry.TelemetryTimeframe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppDestination(val route: String) {
    LIVE("live"),
    APPS("apps"),
    HEALTH("health"),
    CHARTS("charts"),
    KERNEL("kernel")
}

data class TelemetryUiState(
    val activeTab: AppDestination = AppDestination.LIVE,
    val analyticsSectionIndex: Int = 0, // 0 = Sessions, 1 = Diagnostics
    val systemSectionIndex: Int = 0,    // 0 = General, 1 = Notifications, 2 = Appearance, 3 = Logger
    val rootInfo: RootInfo = RootInfo(),
    val hasUsageAccess: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val isSamplingPaused: Boolean = false,
    val isBgServiceRunning: Boolean = false,
    val settings: TelemetrySettings = TelemetrySettings(),
    val liveSnapshot: BatterySnapshot = BatterySnapshot(),
    val chipsetPowerSpec: ChipsetPowerSpec = DevicePowerSpecProbe.detect(),
    val kernelSnapshot: KernelSnapshot = KernelSnapshot(),
    val chargingControl: ChargingControlState = ChargingControlState(),
    val chargerTestPeakWatts: Double = 0.0,
    val chargerTestPeakAmps: Double = 0.0,
    val appUsageList: List<AppUsageTelemetry> = emptyList(),
    val isRefreshingApps: Boolean = false,
    val isRefreshingKernel: Boolean = false,
    val selectedTimeframe: TelemetryTimeframe = TelemetryTimeframe.LIVE_1M,
    val sessionFilterMode: SessionFilterMode = SessionFilterMode.ALL,
    val appFilterMode: AppFilterMode = AppFilterMode.ALL,
    val appSortMode: AppSortMode = AppSortMode.POWER,
    val appSearchQuery: String = "",
    val inspectedApp: AppUsageTelemetry? = null,
    val activeSession: BatterySessionEntity? = null,
    val inspectedSession: BatterySessionEntity? = null,
    val inspectedSessionSamples: List<BatterySampleEntity> = emptyList(),
    val isLoadingSessionSamples: Boolean = false,
    val showAlertsPanel: Boolean = false,
    val totalSamplesLogged: Int = 0,
    val statusToastMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TelemetryRepository.getInstance(application)

    private val _uiState = MutableStateFlow(TelemetryUiState())
    val uiState: StateFlow<TelemetryUiState> = _uiState.asStateFlow()

    private val _timeframeFlow = MutableStateFlow(TelemetryTimeframe.LIVE_1M)
    private val _isAppInForeground = MutableStateFlow(true)
    private val _settingsLoaded = MutableStateFlow(false)
    private var didAutoStartService = false

    val liveOscilloscopeSamples: StateFlow<List<BatterySampleEntity>> =
        repository.observeRecentSamples(limit = 75)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val chartHistorySamples: StateFlow<List<BatterySampleEntity>> =
        _timeframeFlow.flatMapLatest { tf ->
            val since = System.currentTimeMillis() - tf.durationMs
            repository.observeSamplesSince(since)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessionHistory: StateFlow<List<BatterySessionEntity>> =
        repository.observeSessionHistory(limit = 60)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val alertHistory: StateFlow<List<TelemetryAlertEvent>> = AlertMonitor.alertHistory

    val appLogs: StateFlow<List<AppLogEntry>> = AppLogger.entries

    init {
        if (!hasLoggedProcessStart) {
            hasLoggedProcessStart = true
            AppLogger.info("App", "VoltScope started — initializing live hardware telemetry")
        }
        _uiState.update { it.copy(isIgnoringBatteryOptimizations = checkBatteryOptimizationIgnored()) }
        observePreferencesAndCounts()
        probeRootAndInitialize()
        startLiveSamplingLoop()
        startKernelAndAppPeriodicLoop()
    }

    private fun checkBatteryOptimizationIgnored(): Boolean {
        val ctx = getApplication<Application>()
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return runCatching { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
            .getOrDefault(false)
    }

    private fun observePreferencesAndCounts() {
        viewModelScope.launch {
            repository.preferences.settingsFlow.collect { settings ->
                AppLogger.setEnabled(settings.appLoggerEnabled)
                _uiState.update { it.copy(settings = settings) }
                _settingsLoaded.value = true
                if (!didAutoStartService) {
                    didAutoStartService = true
                    if ((settings.keepAliveBackground || settings.nativeNotificationEnabled) &&
                        !BatteryMonitorService.isRunning.value
                    ) {
                        runCatching { BatteryMonitorService.start(getApplication()) }
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.observeTotalSampleCount().collect { count ->
                _uiState.update { it.copy(totalSamplesLogged = count) }
            }
        }
        viewModelScope.launch {
            BatteryMonitorService.isRunning.collect { running ->
                _uiState.update { it.copy(isBgServiceRunning = running) }
            }
        }
        viewModelScope.launch {
            ChargingController.state.collect { ctrl ->
                _uiState.update { it.copy(chargingControl = ctrl) }
            }
        }
        viewModelScope.launch {
            repository.activeSessionFlow.collect { active ->
                _uiState.update { current ->
                    val updatedInspected = if (
                        active != null &&
                        current.inspectedSession?.id == ActiveSessionCheckpointStore.ACTIVE_SESSION_ID
                    ) {
                        active
                    } else {
                        current.inspectedSession
                    }
                    current.copy(
                        activeSession = active,
                        inspectedSession = updatedInspected
                    )
                }
            }
        }
    }

    private fun probeRootAndInitialize() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    rootInfo = it.rootInfo.copy(state = RootState.CHECKING),
                    hasUsageAccess = repository.hasUsageAccess()
                )
            }
            val root = repository.probeRoot()
            if (root.isGranted && !hasLoggedRootGranted) {
                hasLoggedRootGranted = true
                AppLogger.root("Root", "Root granted: ${root.suVersion} (${root.uidSummary})")
            } else if (!root.isGranted && !hasLoggedRootGranted) {
                AppLogger.info("Root", "Running in standard mode: ${root.errorHint.ifBlank { "no su detected" }}")
            }
            val usageGranted = if (root.isGranted && !repository.hasUsageAccess()) {
                repository.grantUsageAccessViaRoot()
            } else {
                repository.hasUsageAccess()
            }
            _uiState.update { it.copy(rootInfo = root, hasUsageAccess = usageGranted) }
            if (root.isGranted) {
                runCatching { repository.probeChargingSwitch() }
            }
            _uiState.update { it.copy(isRefreshingKernel = true, isRefreshingApps = true) }
            refreshKernelSilent()
            _uiState.update { it.copy(isRefreshingKernel = false) }
            refreshAppUsageSilent()
            _uiState.update { it.copy(isRefreshingApps = false) }
        }
    }

    private fun startLiveSamplingLoop() {
        viewModelScope.launch {
            // Wait until persisted user thresholds/settings load from DataStore so tick #1
            // never evaluates alerts against default 1200 mA / 42°C fallbacks.
            _settingsLoaded.first { it }
            var prevIsCharging: Boolean? = null
            while (isActive) {
                // Suspend UI sampling loop completely when app is in background (BatteryMonitorService handles background)
                if (!_isAppInForeground.value) {
                    _isAppInForeground.first { it }
                }
                val state = _uiState.value
                if (!state.isSamplingPaused) {
                    val useRoot = state.rootInfo.isGranted && state.settings.preferRootProbes
                    runCatching {
                        val snapshot = repository.captureAndPersistSample(
                            useRoot = useRoot,
                            settings = state.settings,
                            kernelSnapshot = state.kernelSnapshot,
                            fallbackScreenOnBaselineMs = 0L
                        )
                        val justUnplugged = prevIsCharging == true && !snapshot.isCharging
                        prevIsCharging = snapshot.isCharging
                        _uiState.update { current ->
                            val isPlugged = snapshot.isCharging || snapshot.pluggedSource != "Battery"
                            val nextPeakW = if (isPlugged) maxOf(current.chargerTestPeakWatts, kotlin.math.abs(snapshot.powerWatts)) else 0.0
                            val nextPeakA = if (isPlugged) maxOf(current.chargerTestPeakAmps, kotlin.math.abs(snapshot.amps)) else 0.0
                            val detectedDualCell = snapshot.voltageMv in 6000..11_000
                            val nextSpec = if (snapshot.voltageMv > 0 && detectedDualCell != current.chipsetPowerSpec.isDualCell) {
                                DevicePowerSpecProbe.detect(snapshot.voltageMv)
                            } else {
                                current.chipsetPowerSpec
                            }
                            current.copy(
                                liveSnapshot = snapshot,
                                chipsetPowerSpec = nextSpec,
                                hasUsageAccess = repository.hasUsageAccess(),
                                chargerTestPeakWatts = nextPeakW,
                                chargerTestPeakAmps = nextPeakA
                            )
                        }
                        if (justUnplugged) {
                            refreshAppUsageSilent()
                        }
                        if (state.settings.nativeNotificationEnabled || state.isBgServiceRunning) {
                            BatteryMonitorService.postNativeStatusNotification(
                                context = getApplication(),
                                snapshot = snapshot,
                                settings = state.settings,
                                force = false
                            )
                        }
                    }.onFailure { err ->
                        AppLogger.error("Battery", "Sample capture failed: ${err.message}")
                    }
                }
                val interval = _uiState.value.settings.samplingIntervalMs.coerceAtLeast(1000L)
                delay(interval)
            }
        }
    }

    private fun startKernelAndAppPeriodicLoop() {
        viewModelScope.launch {
            delay(5000L)
            var tick = 0
            while (isActive) {
                // Never run heavy dumpsys/kernel/app scans while app is minimized
                if (!_isAppInForeground.value) {
                    _isAppInForeground.first { it }
                }
                val state = _uiState.value
                if (!state.isSamplingPaused) {
                    // Only run periodic root kernel scans on tabs that display live kernel/sleep stats
                    if (state.activeTab != AppDestination.KERNEL) {
                        refreshKernelSilent()
                    }
                    if (tick % 2 == 0) {
                        refreshAppUsageSilent()
                    }
                    tick++
                }
                delay(20_000L)
            }
        }
    }

    fun setAppInForeground(inForeground: Boolean) {
        val changed = _isAppInForeground.value != inForeground
        _isAppInForeground.value = inForeground
        if (!inForeground) {
            runCatching { repository.flushActiveSessionCheckpointSync() }
        }
        if (changed) {
            AppLogger.info(
                "Power",
                if (inForeground) "App foregrounded — live UI telemetry active"
                else "App backgrounded — paused heavy UI/kernel probes"
            )
        }
    }

    override fun onCleared() {
        runCatching { repository.flushActiveSessionCheckpointSync() }
        super.onCleared()
    }

    fun selectTab(tab: AppDestination) {
        _uiState.update { it.copy(activeTab = tab, inspectedSession = null) }
        when (tab) {
            AppDestination.APPS -> refreshAppUsageNow()
            AppDestination.HEALTH, AppDestination.CHARTS -> refreshKernelNow()
            else -> Unit
        }
    }

    fun openAnalyticsSection(sectionIndex: Int) {
        val clamped = sectionIndex.coerceIn(0, 1)
        _uiState.update {
            it.copy(
                activeTab = AppDestination.CHARTS,
                analyticsSectionIndex = clamped
            )
        }
        if (clamped == 1) refreshKernelNow()
    }

    fun selectAnalyticsSection(sectionIndex: Int) {
        val clamped = sectionIndex.coerceIn(0, 1)
        _uiState.update { it.copy(analyticsSectionIndex = clamped) }
        if (clamped == 1) refreshKernelNow()
    }

    fun selectSystemSection(sectionIndex: Int) {
        _uiState.update { it.copy(systemSectionIndex = sectionIndex.coerceIn(0, 4)) }
    }

    fun openSystemSection(sectionIndex: Int) {
        _uiState.update {
            it.copy(
                activeTab = AppDestination.KERNEL,
                systemSectionIndex = sectionIndex.coerceIn(0, 4)
            )
        }
    }

    fun onResumeFromSettings() {
        val ignored = checkBatteryOptimizationIgnored()
        val granted = repository.hasUsageAccess()
        _uiState.update {
            it.copy(
                hasUsageAccess = granted,
                isIgnoringBatteryOptimizations = ignored
            )
        }
        refreshAppUsageNow()
    }

    fun recheckRootPrivileges() {
        viewModelScope.launch {
            _uiState.update { it.copy(rootInfo = it.rootInfo.copy(state = RootState.CHECKING)) }
            val result = repository.probeRoot()
            if (result.isGranted) {
                AppLogger.root("Root", "Root verified: ${result.suVersion}")
            } else {
                AppLogger.warn("Root", result.errorHint.ifBlank { "Root access unavailable" })
            }
            val usageGranted = if (result.isGranted && !repository.hasUsageAccess()) {
                repository.grantUsageAccessViaRoot()
            } else {
                repository.hasUsageAccess()
            }
            _uiState.update {
                it.copy(
                    rootInfo = result,
                    hasUsageAccess = usageGranted,
                    statusToastMessage = if (result.isGranted) {
                        "Root granted (${result.suVersion})"
                    } else {
                        result.errorHint.ifBlank { "Root access unavailable" }
                    }
                )
            }
            _uiState.update { it.copy(isRefreshingKernel = true, isRefreshingApps = true) }
            refreshKernelSilent()
            _uiState.update { it.copy(isRefreshingKernel = false) }
            refreshAppUsageSilent()
            _uiState.update { it.copy(isRefreshingApps = false) }
        }
    }

    fun grantUsageAccessViaRoot() {
        viewModelScope.launch {
            val root = if (_uiState.value.rootInfo.isGranted) _uiState.value.rootInfo else repository.probeRoot()
            if (!root.isGranted) {
                _uiState.update {
                    it.copy(
                        rootInfo = root,
                        statusToastMessage = "Root required to auto-grant — unlock Restricted Settings in App Info first"
                    )
                }
                return@launch
            }
            val granted = repository.grantUsageAccessViaRoot()
            _uiState.update {
                it.copy(
                    rootInfo = root,
                    hasUsageAccess = granted,
                    statusToastMessage = if (granted) {
                        "Usage Access granted via Root"
                    } else {
                        "Restricted settings unlocked — enable toggle in Usage Settings"
                    }
                )
            }
            if (granted) refreshAppUsageNow()
        }
    }

    fun resetChargeSession() {
        viewModelScope.launch {
            val archived = repository.archiveAndResetChargeSession()
            AppLogger.info("Session", if (archived) "Saved session to history & reset" else "Reset active charge/discharge session")
            _uiState.update {
                it.copy(
                    statusToastMessage = if (archived) {
                        "Session saved to History & reset"
                    } else {
                        "Charge/discharge session reset"
                    }
                )
            }
        }
    }

    fun toggleSamplingPaused() {
        val next = !_uiState.value.isSamplingPaused
        AppLogger.info("Sampling", if (next) "Live sampling paused" else "Live sampling resumed")
        _uiState.update { it.copy(isSamplingPaused = next) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        val updated = _uiState.value.settings.copy(themeMode = mode)
        viewModelScope.launch { repository.preferences.setThemeMode(mode) }
        AppLogger.info("Theme", "Theme mode set to ${mode.label}")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setPopularTheme(theme: AppPopularTheme) {
        val updated = _uiState.value.settings.copy(popularTheme = theme)
        viewModelScope.launch { repository.preferences.setPopularTheme(theme) }
        AppLogger.info("Theme", "Popular theme set to ${theme.label}")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setAmoledPureBlack(enabled: Boolean) {
        val updated = _uiState.value.settings.copy(amoledPureBlack = enabled)
        viewModelScope.launch { repository.preferences.setAmoledPureBlack(enabled) }
        AppLogger.info("Theme", "Pure black AMOLED canvas = $enabled")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setFontType(font: AppFontType) {
        viewModelScope.launch { repository.preferences.setFontType(font) }
        AppLogger.info("Theme", "Font type set to ${font.label}")
    }

    fun setAppFontScale(scale: Float) {
        val clamped = scale.coerceIn(0.75f, 1.35f)
        viewModelScope.launch { repository.preferences.setAppFontScale(clamped) }
    }

    fun setNotificationFontSizeSp(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(10, 20)
        val updated = _uiState.value.settings.copy(notificationFontSizeSp = clamped)
        viewModelScope.launch { repository.preferences.setNotificationFontSizeSp(clamped) }
        AppLogger.info("Notification", "Notification font size set to ${clamped}sp")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setAccentPreset(preset: AppAccentPreset) {
        val updated = _uiState.value.settings.copy(accentPreset = preset)
        viewModelScope.launch { repository.preferences.setAccentPreset(preset) }
        AppLogger.info("Theme", "Accent color set to ${preset.label}")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setCardCornerStyle(style: AppCardCornerStyle) {
        viewModelScope.launch { repository.preferences.setCardCornerStyle(style) }
        AppLogger.info("Theme", "Card corner style set to ${style.label}")
    }

    fun setSurfaceStyle(style: AppSurfaceStyle) {
        viewModelScope.launch { repository.preferences.setSurfaceStyle(style) }
        AppLogger.info("Theme", "Card surface style set to ${style.label}")
    }

    fun setKeepAliveBackground(enabled: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            repository.preferences.setKeepAliveBackground(enabled)
        }
        val notifStillEnabled = _uiState.value.settings.nativeNotificationEnabled
        if (enabled) {
            if (!_uiState.value.isBgServiceRunning) {
                BatteryMonitorService.start(ctx)
            }
            AppLogger.info("Background", "Background protection enabled")
            _uiState.update { it.copy(statusToastMessage = "Background protection active") }
        } else {
            if (!notifStillEnabled && _uiState.value.isBgServiceRunning) {
                BatteryMonitorService.stop(ctx)
            }
            AppLogger.info("Background", "Background protection disabled")
            _uiState.update { it.copy(statusToastMessage = "Background keep-alive turned off") }
        }
    }

    fun setStartOnBoot(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setStartOnBoot(enabled) }
        AppLogger.info("Boot", "Start on boot ${if (enabled) "enabled" else "disabled"}")
        _uiState.update {
            it.copy(
                statusToastMessage = if (enabled) {
                    "VoltScope will auto-start on boot"
                } else {
                    "Start on boot disabled"
                }
            )
        }
    }

    fun whitelistBatteryOptimizationViaRoot() {
        viewModelScope.launch {
            if (!_uiState.value.rootInfo.isGranted) {
                _uiState.update { it.copy(statusToastMessage = "Root required for automatic whitelist") }
                return@launch
            }
            val ok = repository.whitelistBatteryOptimizationRoot()
            val ignored = checkBatteryOptimizationIgnored()
            _uiState.update {
                it.copy(
                    isIgnoringBatteryOptimizations = ignored,
                    statusToastMessage = if (ok || ignored) {
                        "Added VoltScope to Android Doze whitelist"
                    } else {
                        "Could not apply Doze whitelist via root"
                    }
                )
            }
        }
    }

    fun setNativeNotificationEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        val updated = _uiState.value.settings.copy(nativeNotificationEnabled = enabled)
        viewModelScope.launch {
            repository.preferences.setNativeNotificationEnabled(enabled)
        }
        if (enabled) {
            BatteryMonitorService.postNativeStatusNotification(
                context = ctx,
                snapshot = _uiState.value.liveSnapshot,
                settings = updated,
                force = true
            )
            AppLogger.info("Notification", "Pinned status-bar & lockscreen notification enabled")
            _uiState.update { it.copy(statusToastMessage = "Pinned status-bar notification enabled") }
        } else {
            if (!_uiState.value.settings.keepAliveBackground) {
                BatteryMonitorService.stop(ctx)
            } else {
                BatteryMonitorService.cancelNativeStatusNotification(ctx)
            }
            AppLogger.info("Notification", "Pinned status-bar notification disabled")
            _uiState.update { it.copy(statusToastMessage = "Native status notification hidden") }
        }
    }

    fun setLockscreenNotificationEnabled(enabled: Boolean) {
        val updated = _uiState.value.settings.copy(lockscreenNotificationEnabled = enabled)
        viewModelScope.launch { repository.preferences.setLockscreenNotificationEnabled(enabled) }
        AppLogger.info("Notification", "Lockscreen notification ${if (enabled) "enabled" else "hidden"}")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setNotificationUpdateInterval(intervalMs: Long) {
        val updated = _uiState.value.settings.copy(notificationUpdateIntervalMs = intervalMs)
        viewModelScope.launch { repository.preferences.setNotificationUpdateInterval(intervalMs) }
        AppLogger.info("Notification", "Notification refresh cycle set to ${intervalMs / 1000}s")
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setNotifShowElectrical(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowElectrical = show)
        viewModelScope.launch { repository.preferences.setNotifShowElectrical(show) }
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setNotifShowTempVoltage(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowTempVoltage = show)
        viewModelScope.launch { repository.preferences.setNotifShowTempVoltage(show) }
        refreshLiveNotificationIfActive(updated, force = true)
    }

    fun setNotifShowEta(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowEta = show)
        viewModelScope.launch { repository.preferences.setNotifShowEta(show) }
        refreshLiveNotificationIfActive(updated, force = true)
    }

    private fun refreshLiveNotificationIfActive(settings: TelemetrySettings, force: Boolean = false) {
        if (settings.nativeNotificationEnabled || _uiState.value.isBgServiceRunning) {
            BatteryMonitorService.postNativeStatusNotification(
                context = getApplication(),
                snapshot = _uiState.value.liveSnapshot,
                settings = settings,
                force = force
            )
        }
    }

    fun setSamplingInterval(intervalMs: Long) {
        viewModelScope.launch { repository.preferences.setSamplingInterval(intervalMs) }
        AppLogger.info("Sampling", "Interval set to ${intervalMs / 1000}s")
    }

    fun setPreferRootProbes(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferences.setPreferRootProbes(enabled)
            AppLogger.info("Root", "Prefer root hardware probes = $enabled")
            refreshKernelNow()
        }
    }

    fun setShowSystemApps(show: Boolean) {
        viewModelScope.launch { repository.preferences.setShowSystemApps(show) }
    }

    fun setShowAlertsPanel(show: Boolean) {
        _uiState.update { it.copy(showAlertsPanel = show) }
    }

    fun setAlertsEnabled(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(alertsEnabled = enabled)) }
        viewModelScope.launch { repository.preferences.setAlertsEnabled(enabled) }
    }

    fun setThermalThresholdC(tempC: Double) {
        val clamped = tempC.coerceIn(34.0, 55.0)
        _uiState.update { it.copy(settings = it.settings.copy(thermalThresholdC = clamped)) }
        viewModelScope.launch { repository.preferences.setThermalThresholdC(clamped) }
        AppLogger.info("Alert", "Thermal alert threshold set to ${clamped.toInt()}°C")
    }

    fun setHighDrainAlertEnabled(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(highDrainAlertEnabled = enabled)) }
        viewModelScope.launch { repository.preferences.setHighDrainAlertEnabled(enabled) }
        AppLogger.info("Alert", "High drain warning ${if (enabled) "enabled" else "disabled"}")
    }

    fun setHighDrainThresholdMa(drainMa: Double) {
        val clamped = drainMa.coerceIn(300.0, 8000.0)
        _uiState.update { it.copy(settings = it.settings.copy(highDrainThresholdMa = clamped)) }
        viewModelScope.launch { repository.preferences.setHighDrainThresholdMa(clamped) }
        AppLogger.info("Alert", "High drain alert threshold set to ${clamped.toInt()} mA")
    }

    fun setChargeTargetEnabled(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(chargeTargetEnabled = enabled)) }
        viewModelScope.launch { repository.preferences.setChargeTargetEnabled(enabled) }
    }

    fun setChargeTargetPercent(percent: Int) {
        val clamped = percent.coerceIn(50, 95)
        _uiState.update { it.copy(settings = it.settings.copy(chargeTargetPercent = clamped)) }
        viewModelScope.launch { repository.preferences.setChargeTargetPercent(clamped) }
    }

    fun setFullChargeAlertEnabled(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(fullChargeAlertEnabled = enabled)) }
        viewModelScope.launch { repository.preferences.setFullChargeAlertEnabled(enabled) }
        AppLogger.info("Alert", "100% full-charge milestone ${if (enabled) "enabled" else "disabled"}")
    }

    fun setLowBatteryAlertEnabled(enabled: Boolean) {
        _uiState.update { it.copy(settings = it.settings.copy(lowBatteryAlertEnabled = enabled)) }
        viewModelScope.launch { repository.preferences.setLowBatteryAlertEnabled(enabled) }
        AppLogger.info("Alert", "Low-battery milestone ${if (enabled) "enabled" else "disabled"}")
    }

    fun setLowBatteryThresholdPercent(percent: Int) {
        val clamped = percent.coerceIn(5, 35)
        _uiState.update { it.copy(settings = it.settings.copy(lowBatteryThresholdPercent = clamped)) }
        viewModelScope.launch { repository.preferences.setLowBatteryThresholdPercent(clamped) }
    }

    fun setUnplugAlertEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setUnplugAlertEnabled(enabled) }
        AppLogger.info("Alert", "Charger unplug alert ${if (enabled) "enabled" else "disabled"}")
    }

    fun setUnplugAlertOnlyBelowTarget(onlyBelow: Boolean) {
        viewModelScope.launch { repository.preferences.setUnplugAlertOnlyBelowTarget(onlyBelow) }
    }

    fun setAlertFeedbackMode(mode: AlertFeedbackMode) {
        viewModelScope.launch { repository.preferences.setAlertFeedbackMode(mode) }
        AppLogger.info("Alert", "Milestone alert feedback set to ${mode.label}")
    }

    fun setRespectQuietDnd(respect: Boolean) {
        viewModelScope.launch { repository.preferences.setRespectQuietDnd(respect) }
    }

    fun testMilestoneAlert() {
        val state = _uiState.value
        AlertMonitor.triggerTestFeedback(
            context = getApplication(),
            snapshot = state.liveSnapshot,
            settings = state.settings
        )
        _uiState.update {
            it.copy(statusToastMessage = "Triggered ${state.settings.alertFeedbackMode.label} test alert")
        }
    }

    fun setRootChargeLimitEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferences.setRootChargeLimitEnabled(enabled)
            AppLogger.info("ChargeCtrl", "Root charge limit enabled = $enabled")
            if (!enabled && _uiState.value.rootInfo.isGranted && !_uiState.value.settings.manualChargePause) {
                repository.setChargingPausedRoot(false, "Auto limit disabled")
            }
            _uiState.update {
                it.copy(
                    statusToastMessage = if (enabled) {
                        "Root charge limit enabled (${_uiState.value.settings.rootChargeLimitPercent}%)"
                    } else {
                        "Root charge limit turned off"
                    }
                )
            }
        }
    }

    fun setRootChargeLimitPercent(percent: Int) {
        val clamped = percent.coerceIn(50, 95)
        viewModelScope.launch { repository.preferences.setRootChargeLimitPercent(clamped) }
        AppLogger.info("ChargeCtrl", "Root charge limit set to $clamped%")
    }

    fun setRootThermalChargePauseEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setRootThermalChargePauseEnabled(enabled) }
        AppLogger.info("ChargeCtrl", "Thermal charge pause = $enabled")
    }

    fun setRootThermalPauseTempC(tempC: Double) {
        val clamped = tempC.coerceIn(36.0, 48.0)
        viewModelScope.launch { repository.preferences.setRootThermalPauseTempC(clamped) }
        AppLogger.info("ChargeCtrl", "Thermal charge pause temp set to ${clamped.toInt()}°C")
    }

    fun toggleManualChargePause() {
        viewModelScope.launch {
            if (!_uiState.value.rootInfo.isGranted) {
                _uiState.update { it.copy(statusToastMessage = "Root access required to pause/bypass charging") }
                return@launch
            }
            val nextPaused = !_uiState.value.settings.manualChargePause
            repository.preferences.setManualChargePause(nextPaused)
            val ok = repository.setChargingPausedRoot(
                paused = nextPaused,
                reason = if (nextPaused) "Manual bypass/pause" else "Manual resume"
            )
            _uiState.update {
                it.copy(
                    statusToastMessage = when {
                        !ok -> "Charging switch write unsupported on this kernel"
                        nextPaused -> "Charging paused / bypass active"
                        else -> "Charging resumed"
                    }
                )
            }
        }
    }

    fun resetChargerSpeedPeak() {
        _uiState.update {
            it.copy(
                chargerTestPeakWatts = 0.0,
                chargerTestPeakAmps = 0.0,
                statusToastMessage = "Charger peak readout reset"
            )
        }
    }

    fun forceStopAppViaRoot(packageName: String, appLabel: String) {
        viewModelScope.launch {
            if (!_uiState.value.rootInfo.isGranted) {
                _uiState.update { it.copy(statusToastMessage = "Root required to force-stop apps") }
                return@launch
            }
            val ok = repository.forceStopAppViaRoot(packageName)
            _uiState.update {
                it.copy(
                    statusToastMessage = if (ok) "Force-stopped $appLabel" else "Failed to stop $appLabel"
                )
            }
            if (ok) refreshKernelNow()
        }
    }

    fun restrictAppBackgroundViaRoot(packageName: String, appLabel: String) {
        viewModelScope.launch {
            if (!_uiState.value.rootInfo.isGranted) {
                _uiState.update { it.copy(statusToastMessage = "Root required to restrict background apps") }
                return@launch
            }
            val ok = repository.restrictAppBackgroundViaRoot(packageName)
            _uiState.update {
                it.copy(
                    statusToastMessage = if (ok) "Restricted background wakeups for $appLabel" else "Failed to restrict $appLabel"
                )
            }
            if (ok) refreshKernelNow()
        }
    }

    fun clearAlerts() {
        AlertMonitor.clearAlerts()
        AppLogger.info("Alert", "Alert log cleared")
        _uiState.update { it.copy(statusToastMessage = "Alert log cleared") }
    }

    fun selectTimeframe(timeframe: TelemetryTimeframe) {
        _uiState.update { it.copy(selectedTimeframe = timeframe) }
        _timeframeFlow.value = timeframe
    }

    fun setSessionFilterMode(mode: SessionFilterMode) {
        _uiState.update { it.copy(sessionFilterMode = mode) }
    }

    fun deleteSession(id: Long) {
        if (_uiState.value.inspectedSession?.id == id) {
            _uiState.update { it.copy(inspectedSession = null, inspectedSessionSamples = emptyList()) }
        }
        viewModelScope.launch { repository.deleteSession(id) }
    }

    fun inspectSession(session: BatterySessionEntity?) {
        if (session == null) {
            _uiState.update {
                it.copy(
                    inspectedSession = null,
                    inspectedSessionSamples = emptyList(),
                    isLoadingSessionSamples = false
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                inspectedSession = session,
                inspectedSessionSamples = emptyList(),
                isLoadingSessionSamples = true
            )
        }
        viewModelScope.launch {
            val isLive = session.id == ActiveSessionCheckpointStore.ACTIVE_SESSION_ID
            val rangeEnd = if (isLive) {
                maxOf(session.endTimeMs, System.currentTimeMillis()) + 2_000L
            } else {
                session.endTimeMs + 2_000L
            }
            val rawLoaded = runCatching {
                repository.getSamplesInRange(
                    startMs = session.startTimeMs.coerceAtLeast(0L),
                    endMs = rangeEnd
                )
            }.getOrDefault(emptyList())
            val stateMatched = rawLoaded.filter { it.isCharging == session.isCharging }
            val loaded = if (stateMatched.size >= 2) stateMatched else rawLoaded
            _uiState.update { current ->
                if (current.inspectedSession?.id == session.id) {
                    current.copy(
                        inspectedSessionSamples = loaded,
                        isLoadingSessionSamples = false
                    )
                } else {
                    current
                }
            }
        }
    }

    fun clearSessionHistory() {
        viewModelScope.launch {
            repository.clearSessionHistory()
            AppLogger.info("Session", "Session history cleared")
            _uiState.update { it.copy(statusToastMessage = "Session history cleared") }
        }
    }

    fun setAppFilterMode(mode: AppFilterMode) {
        _uiState.update { it.copy(appFilterMode = mode) }
    }

    fun setAppSortMode(mode: AppSortMode) {
        _uiState.update { it.copy(appSortMode = mode) }
    }

    fun setAppSearchQuery(query: String) {
        _uiState.update { it.copy(appSearchQuery = query) }
    }

    fun inspectApp(app: AppUsageTelemetry?) {
        _uiState.update { it.copy(inspectedApp = app) }
    }

    fun refreshAppUsageNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingApps = true) }
            refreshAppUsageSilent()
            _uiState.update { it.copy(isRefreshingApps = false) }
        }
    }

    private suspend fun refreshAppUsageSilent() {
        val state = _uiState.value
        val useRoot = state.rootInfo.isGranted && state.settings.preferRootProbes
        val capacityMah = (state.liveSnapshot.fullChargeCapacityMah
            ?: state.liveSnapshot.designCapacityMah
            ?: 4500).toDouble()
        val now = System.currentTimeMillis()
        val persistedUnpluggedMs = runCatching {
            repository.preferences.settingsFlow.first().lastUnpluggedAtMs
        }.getOrDefault(state.settings.lastUnpluggedAtMs)
        val rootRealtimeMs = state.kernelSnapshot.rootBatteryRealtimeMs?.takeIf { it > 0L }
        val rootDerivedSinceMs = rootRealtimeMs?.let { (now - it).coerceAtLeast(0L) }
        val sinceMs = when {
            // If Android reset batterystats more recently than our saved timestamp
            // (e.g., phone was charged & unplugged while BG Monitor was off), trust Android's unplugged clock
            rootDerivedSinceMs != null && (persistedUnpluggedMs <= 0L || rootDerivedSinceMs > persistedUnpluggedMs + 90_000L) ->
                rootDerivedSinceMs
            persistedUnpluggedMs > 0L -> persistedUnpluggedMs
            rootDerivedSinceMs != null -> rootDerivedSinceMs
            state.liveSnapshot.totalTimeMs > 0L && !state.liveSnapshot.isCharging ->
                (now - state.liveSnapshot.totalTimeMs).coerceAtLeast(now - 7L * 86_400_000L)
            else -> now - 86_400_000L
        }
        runCatching {
            val apps = repository.collectAppUsage(
                sinceMs = sinceMs,
                useRoot = useRoot,
                avgCurrentMa = state.liveSnapshot.averageCurrentMa,
                batteryCapacityMah = capacityMah,
                activeWakelocks = state.kernelSnapshot.activeUserspaceWakelocks
            )
            _uiState.update { current ->
                val updatedInspected = current.inspectedApp?.let { sel ->
                    apps.firstOrNull { it.packageName == sel.packageName } ?: sel
                }
                current.copy(
                    appUsageList = apps,
                    hasUsageAccess = repository.hasUsageAccess(),
                    inspectedApp = updatedInspected
                )
            }
        }.onFailure { err ->
            AppLogger.error("AppUsage", "Usage collection error: ${err.message}")
        }
    }

    fun refreshKernelNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingKernel = true) }
            refreshKernelSilent()
            _uiState.update { it.copy(isRefreshingKernel = false) }
        }
    }

    private suspend fun refreshKernelSilent() {
        val state = _uiState.value
        val useRoot = state.rootInfo.isGranted && state.settings.preferRootProbes
        runCatching {
            val kernel = repository.sampleKernel(useRoot = useRoot)
            BatteryMonitorService.updateKernelSnapshot(kernel)
            _uiState.update { it.copy(kernelSnapshot = kernel) }
        }.onFailure { err ->
            AppLogger.error("Kernel", "Kernel probe error: ${err.message}")
        }
    }

    fun resetRootBatteryStats() {
        viewModelScope.launch {
            if (!_uiState.value.rootInfo.isGranted) {
                _uiState.update { it.copy(statusToastMessage = "Root required to reset batterystats") }
                return@launch
            }
            val ok = repository.resetBatteryStatsRoot()
            _uiState.update {
                it.copy(
                    statusToastMessage = if (ok) "dumpsys batterystats reset" else "Reset failed"
                )
            }
            if (ok) refreshAppUsageNow()
        }
    }

    fun clearTelemetryLog() {
        viewModelScope.launch {
            repository.clearHistory()
            AppLogger.info("Telemetry", "Telemetry waveform history cleared")
            _uiState.update { it.copy(statusToastMessage = "Telemetry history cleared") }
        }
    }

    fun setAppLoggerEnabled(enabled: Boolean) {
        AppLogger.setEnabled(enabled)
        if (enabled) {
            AppLogger.info("Logger", "App logger enabled")
        }
        viewModelScope.launch { repository.preferences.setAppLoggerEnabled(enabled) }
        _uiState.update {
            it.copy(
                statusToastMessage = if (enabled) "App logger enabled" else "App logger turned off"
            )
        }
    }

    fun clearAppLogs() {
        AppLogger.clear()
        _uiState.update { it.copy(statusToastMessage = "App log cleared") }
    }

    fun toggleBackgroundMonitorService() {
        setKeepAliveBackground(!_uiState.value.isBgServiceRunning)
    }

    fun consumeStatusToast() {
        _uiState.update { it.copy(statusToastMessage = null) }
    }

    companion object {
        @Volatile
        private var hasLoggedProcessStart: Boolean = false

        @Volatile
        private var hasLoggedRootGranted: Boolean = false
    }
}
