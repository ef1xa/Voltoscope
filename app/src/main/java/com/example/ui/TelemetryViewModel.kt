package com.example.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppAccentPreset
import com.example.data.AppFontType
import com.example.data.AppThemeMode
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import com.example.data.TelemetryRepository
import com.example.data.TelemetrySettings
import com.example.service.BatteryMonitorService
import com.example.telemetry.AlertMonitor
import com.example.telemetry.AppFilterMode
import com.example.telemetry.AppSortMode
import com.example.telemetry.AppUsageTelemetry
import com.example.telemetry.BatterySnapshot
import com.example.telemetry.KernelSnapshot
import com.example.telemetry.RootInfo
import com.example.telemetry.RootState
import com.example.telemetry.SessionFilterMode
import com.example.telemetry.TelemetryAlertEvent
import com.example.telemetry.TelemetrySimulator
import com.example.telemetry.TelemetryTimeframe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppDestination(val route: String) {
    LIVE("live"),
    APPS("apps"),
    CHARTS("charts"),
    KERNEL("kernel")
}

data class TelemetryUiState(
    val activeTab: AppDestination = AppDestination.LIVE,
    val isSimulationMode: Boolean = TelemetrySimulator.isLikelyEmulator(),
    val rootInfo: RootInfo = RootInfo(),
    val hasUsageAccess: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val isSamplingPaused: Boolean = false,
    val isBgServiceRunning: Boolean = false,
    val settings: TelemetrySettings = TelemetrySettings(),
    val liveSnapshot: BatterySnapshot = BatterySnapshot(),
    val kernelSnapshot: KernelSnapshot = KernelSnapshot(),
    val appUsageList: List<AppUsageTelemetry> = emptyList(),
    val isRefreshingApps: Boolean = false,
    val isRefreshingKernel: Boolean = false,
    val selectedTimeframe: TelemetryTimeframe = TelemetryTimeframe.LIVE_1M,
    val sessionFilterMode: SessionFilterMode = SessionFilterMode.ALL,
    val appFilterMode: AppFilterMode = AppFilterMode.ALL,
    val appSortMode: AppSortMode = AppSortMode.POWER,
    val appSearchQuery: String = "",
    val inspectedApp: AppUsageTelemetry? = null,
    val showAlertsPanel: Boolean = false,
    val totalSamplesLogged: Int = 0,
    val statusToastMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TelemetryRepository(application)
    private val initialSimMode = TelemetrySimulator.isLikelyEmulator()

    private val _uiState = MutableStateFlow(
        TelemetryUiState(
            isSimulationMode = initialSimMode,
            selectedTimeframe = if (initialSimMode) TelemetryTimeframe.HOUR_24 else TelemetryTimeframe.LIVE_1M
        )
    )
    val uiState: StateFlow<TelemetryUiState> = _uiState.asStateFlow()

    private val _simModeFlow = MutableStateFlow(initialSimMode)
    private val _timeframeFlow = MutableStateFlow(
        if (initialSimMode) TelemetryTimeframe.HOUR_24 else TelemetryTimeframe.LIVE_1M
    )

    private val _simSamples = MutableStateFlow(TelemetrySimulator.buildInitialSamples())
    private val _simSessions = MutableStateFlow(TelemetrySimulator.buildSessionHistory())
    private val _simAlerts = MutableStateFlow(TelemetrySimulator.buildSampleAlerts())
    private var simTick = 0
    private var didAutoStartKeepAlive = false

    private val realRecentSamples = repository.observeRecentSamples(limit = 75)
    private val realHistorySamples = _timeframeFlow.flatMapLatest { tf ->
        val since = System.currentTimeMillis() - tf.durationMs
        repository.observeSamplesSince(since)
    }
    private val realSessionHistory = repository.observeSessionHistory(limit = 60)

    val liveOscilloscopeSamples: StateFlow<List<BatterySampleEntity>> =
        combine(_simModeFlow, _simSamples, realRecentSamples) { isSim, simList, realList ->
            if (isSim) simList.takeLast(75) else realList
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val chartHistorySamples: StateFlow<List<BatterySampleEntity>> =
        combine(_simModeFlow, _timeframeFlow, _simSamples, realHistorySamples) { isSim, tf, simList, realList ->
            if (isSim) {
                val cutoff = System.currentTimeMillis() - tf.durationMs
                val filtered = simList.filter { it.timestampMs >= cutoff }
                if (filtered.size >= 2) filtered else simList.takeLast(20)
            } else {
                realList
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessionHistory: StateFlow<List<BatterySessionEntity>> =
        combine(_simModeFlow, _simSessions, realSessionHistory) { isSim, simList, realList ->
            if (isSim) simList else realList
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val alertHistory: StateFlow<List<TelemetryAlertEvent>> =
        combine(_simModeFlow, _simAlerts, AlertMonitor.alertHistory) { isSim, simList, realList ->
            if (isSim) simList else realList
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        _uiState.update { it.copy(isIgnoringBatteryOptimizations = checkBatteryOptimizationIgnored()) }
        observePreferencesAndCounts()
        if (initialSimMode) {
            applySimulationStateNow()
        } else {
            probeRootAndInitialize()
        }
        startLiveSamplingLoop()
        startKernelAndAppPeriodicLoop()
    }

    private fun checkBatteryOptimizationIgnored(): Boolean {
        val ctx = getApplication<Application>()
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return runCatching { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
            .getOrDefault(false)
    }

    private fun applySimulationStateNow() {
        val now = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isSimulationMode = true,
                rootInfo = TelemetrySimulator.buildRootInfo(now),
                hasUsageAccess = true,
                liveSnapshot = TelemetrySimulator.buildLiveSnapshot(simTick, now),
                kernelSnapshot = TelemetrySimulator.buildKernelSnapshot(simTick, now),
                appUsageList = TelemetrySimulator.buildAppUsageList(now),
                totalSamplesLogged = _simSamples.value.size
            )
        }
    }

    fun toggleSimulationMode() {
        val nextSim = !_uiState.value.isSimulationMode
        _simModeFlow.value = nextSim
        if (nextSim) {
            simTick = 0
            _simSamples.value = TelemetrySimulator.buildInitialSamples()
            _simSessions.value = TelemetrySimulator.buildSessionHistory()
            _simAlerts.value = TelemetrySimulator.buildSampleAlerts()
            _timeframeFlow.value = TelemetryTimeframe.HOUR_24
            _uiState.update {
                it.copy(
                    isSimulationMode = true,
                    selectedTimeframe = TelemetryTimeframe.HOUR_24,
                    inspectedApp = null,
                    statusToastMessage = "10% Drain Emulator Simulation enabled"
                )
            }
            applySimulationStateNow()
        } else {
            _timeframeFlow.value = TelemetryTimeframe.LIVE_1M
            _uiState.update {
                it.copy(
                    isSimulationMode = false,
                    selectedTimeframe = TelemetryTimeframe.LIVE_1M,
                    inspectedApp = null,
                    appUsageList = emptyList(),
                    kernelSnapshot = KernelSnapshot(),
                    statusToastMessage = "Switched to Live Hardware Telemetry"
                )
            }
            probeRootAndInitialize()
        }
    }

    private fun observePreferencesAndCounts() {
        viewModelScope.launch {
            repository.preferences.settingsFlow.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
                if (!didAutoStartKeepAlive) {
                    didAutoStartKeepAlive = true
                    if (settings.keepAliveBackground && !BatteryMonitorService.isRunning.value) {
                        runCatching { BatteryMonitorService.start(getApplication()) }
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.observeTotalSampleCount().collect { count ->
                if (!_uiState.value.isSimulationMode) {
                    _uiState.update { it.copy(totalSamplesLogged = count) }
                }
            }
        }
        viewModelScope.launch {
            BatteryMonitorService.isRunning.collect { running ->
                _uiState.update { it.copy(isBgServiceRunning = running) }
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
            val usageGranted = if (root.isGranted && !repository.hasUsageAccess()) {
                repository.grantUsageAccessViaRoot()
            } else {
                repository.hasUsageAccess()
            }
            _uiState.update { it.copy(rootInfo = root, hasUsageAccess = usageGranted) }
            refreshKernelNow()
            refreshAppUsageNow()
        }
    }

    private fun startLiveSamplingLoop() {
        viewModelScope.launch {
            while (isActive) {
                val state = _uiState.value
                if (!state.isSamplingPaused) {
                    if (state.isSimulationMode) {
                        simTick++
                        val now = System.currentTimeMillis()
                        val tickSample = TelemetrySimulator.nextLiveTickSample(simTick, now)
                        val simSnap = TelemetrySimulator.buildLiveSnapshot(simTick, now)
                        _simSamples.update { (it + tickSample).takeLast(140) }
                        _uiState.update {
                            it.copy(
                                liveSnapshot = simSnap,
                                kernelSnapshot = TelemetrySimulator.buildKernelSnapshot(simTick, now),
                                totalSamplesLogged = _simSamples.value.size
                            )
                        }
                        if (state.settings.nativeNotificationEnabled) {
                            BatteryMonitorService.postNativeStatusNotification(
                                getApplication(),
                                simSnap,
                                state.settings
                            )
                        }
                    } else {
                        val useRoot = state.rootInfo.isGranted && state.settings.preferRootProbes
                        val fallbackSoT = state.appUsageList.sumOf { it.screenOnTimeMs }
                        runCatching {
                            val snapshot = repository.captureAndPersistSample(
                                useRoot = useRoot,
                                settings = state.settings,
                                kernelSnapshot = state.kernelSnapshot,
                                fallbackScreenOnBaselineMs = fallbackSoT
                            )
                            _uiState.update {
                                it.copy(
                                    liveSnapshot = snapshot,
                                    hasUsageAccess = repository.hasUsageAccess()
                                )
                            }
                            if (state.settings.nativeNotificationEnabled) {
                                BatteryMonitorService.postNativeStatusNotification(
                                    getApplication(),
                                    snapshot,
                                    state.settings
                                )
                            }
                        }
                    }
                }
                val interval = _uiState.value.settings.samplingIntervalMs.coerceAtLeast(1000L)
                delay(interval)
            }
        }
    }

    fun resetChargeSession() {
        viewModelScope.launch {
            if (_uiState.value.isSimulationMode) {
                val snap = _uiState.value.liveSnapshot
                val now = System.currentTimeMillis()
                val manual = BatterySessionEntity(
                    id = now,
                    isCharging = snap.isCharging,
                    pluggedSource = snap.pluggedSource,
                    startTimeMs = now - snap.sessionElapsedMs,
                    endTimeMs = now,
                    durationMs = snap.sessionElapsedMs,
                    startLevel = (snap.levelPercent - snap.sessionLevelDelta).coerceIn(0, 100),
                    endLevel = snap.levelPercent,
                    levelDelta = snap.sessionLevelDelta,
                    mahDelta = snap.sessionMahDelta,
                    screenOnMs = snap.screenOnTimeMs,
                    screenOffMs = snap.screenOffTimeMs,
                    deepSleepMs = snap.deepSleepMs,
                    avgPowerWatts = snap.powerWatts,
                    peakPowerWatts = snap.sessionPeakWatts,
                    avgCurrentMa = snap.averageCurrentMa,
                    peakAmps = snap.sessionPeakAmps,
                    avgTempC = snap.temperatureC,
                    maxTempC = snap.temperatureC + 3.2,
                    ratePercentPerHr = snap.sessionRatePercentPerHr
                )
                _simSessions.update { listOf(manual) + it }
                _uiState.update { it.copy(statusToastMessage = "Simulated 10% session saved to History") }
                return@launch
            }
            val archived = repository.archiveAndResetChargeSession()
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

    private fun startKernelAndAppPeriodicLoop() {
        viewModelScope.launch {
            delay(2500L)
            var tick = 0
            while (isActive) {
                val state = _uiState.value
                if (!state.isSamplingPaused && !state.isSimulationMode) {
                    refreshKernelSilent()
                    if (tick % 3 == 0) {
                        refreshAppUsageSilent()
                    }
                    tick++
                }
                delay(5000L)
            }
        }
    }

    fun selectTab(tab: AppDestination) {
        _uiState.update { it.copy(activeTab = tab) }
        if (!_uiState.value.isSimulationMode) {
            when (tab) {
                AppDestination.APPS -> refreshAppUsageNow()
                AppDestination.KERNEL -> refreshKernelNow()
                else -> Unit
            }
        }
    }

    fun onResumeFromSettings() {
        val ignored = checkBatteryOptimizationIgnored()
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(isIgnoringBatteryOptimizations = ignored) }
            return
        }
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
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(statusToastMessage = "Simulated Root active — tap SIM pill to test real device") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(rootInfo = it.rootInfo.copy(state = RootState.CHECKING)) }
            val result = repository.probeRoot()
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
            refreshKernelNow()
            refreshAppUsageNow()
        }
    }

    fun grantUsageAccessViaRoot() {
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(hasUsageAccess = true, statusToastMessage = "Usage Access active in Demo mode") }
            return
        }
        viewModelScope.launch {
            val root = if (_uiState.value.rootInfo.isGranted) _uiState.value.rootInfo else repository.probeRoot()
            if (!root.isGranted) {
                _uiState.update {
                    it.copy(
                        rootInfo = root,
                        statusToastMessage = "Root required to auto-grant Usage Access — unlock Restricted Settings in App Info first"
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

    fun toggleSamplingPaused() {
        _uiState.update { it.copy(isSamplingPaused = !it.isSamplingPaused) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { repository.preferences.setThemeMode(mode) }
    }

    fun setFontType(font: AppFontType) {
        viewModelScope.launch { repository.preferences.setFontType(font) }
    }

    fun setAccentPreset(preset: AppAccentPreset) {
        viewModelScope.launch { repository.preferences.setAccentPreset(preset) }
    }

    fun setKeepAliveBackground(enabled: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            repository.preferences.setKeepAliveBackground(enabled)
        }
        if (enabled) {
            if (!_uiState.value.isBgServiceRunning) {
                BatteryMonitorService.start(ctx)
            }
            _uiState.update { it.copy(statusToastMessage = "Background protection active") }
        } else {
            if (_uiState.value.isBgServiceRunning) {
                BatteryMonitorService.stop(ctx)
            }
            _uiState.update { it.copy(statusToastMessage = "Background keep-alive stopped") }
        }
    }

    fun whitelistBatteryOptimizationViaRoot() {
        if (_uiState.value.isSimulationMode) {
            _uiState.update {
                it.copy(statusToastMessage = "Switch to Live Device to apply root Doze whitelist")
            }
            return
        }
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
            BatteryMonitorService.postNativeStatusNotification(ctx, _uiState.value.liveSnapshot, updated)
            _uiState.update { it.copy(statusToastMessage = "Native status notification enabled") }
        } else {
            BatteryMonitorService.cancelNativeStatusNotification(ctx)
            _uiState.update { it.copy(statusToastMessage = "Native status notification hidden") }
        }
    }

    fun setNotifShowElectrical(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowElectrical = show)
        viewModelScope.launch { repository.preferences.setNotifShowElectrical(show) }
        refreshLiveNotificationIfActive(updated)
    }

    fun setNotifShowTempVoltage(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowTempVoltage = show)
        viewModelScope.launch { repository.preferences.setNotifShowTempVoltage(show) }
        refreshLiveNotificationIfActive(updated)
    }

    fun setNotifShowEta(show: Boolean) {
        val updated = _uiState.value.settings.copy(notifShowEta = show)
        viewModelScope.launch { repository.preferences.setNotifShowEta(show) }
        refreshLiveNotificationIfActive(updated)
    }

    private fun refreshLiveNotificationIfActive(settings: TelemetrySettings) {
        if (settings.nativeNotificationEnabled || _uiState.value.isBgServiceRunning) {
            BatteryMonitorService.postNativeStatusNotification(
                getApplication(),
                _uiState.value.liveSnapshot,
                settings
            )
        }
    }

    fun setSamplingInterval(intervalMs: Long) {
        viewModelScope.launch { repository.preferences.setSamplingInterval(intervalMs) }
    }

    fun setPreferRootProbes(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferences.setPreferRootProbes(enabled)
            if (!_uiState.value.isSimulationMode) refreshKernelNow()
        }
    }

    fun setShowSystemApps(show: Boolean) {
        viewModelScope.launch { repository.preferences.setShowSystemApps(show) }
    }

    fun setShowAlertsPanel(show: Boolean) {
        _uiState.update { it.copy(showAlertsPanel = show) }
    }

    fun setAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setAlertsEnabled(enabled) }
    }

    fun setThermalThresholdC(tempC: Double) {
        viewModelScope.launch { repository.preferences.setThermalThresholdC(tempC) }
    }

    fun setHighDrainThresholdMa(drainMa: Double) {
        viewModelScope.launch { repository.preferences.setHighDrainThresholdMa(drainMa) }
    }

    fun setChargeTargetEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setChargeTargetEnabled(enabled) }
    }

    fun setChargeTargetPercent(percent: Int) {
        viewModelScope.launch { repository.preferences.setChargeTargetPercent(percent) }
    }

    fun clearAlerts() {
        if (_uiState.value.isSimulationMode) {
            _simAlerts.value = emptyList()
        } else {
            AlertMonitor.clearAlerts()
        }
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
        if (_uiState.value.isSimulationMode) {
            _simSessions.update { it.filterNot { s -> s.id == id } }
        } else {
            viewModelScope.launch { repository.deleteSession(id) }
        }
    }

    fun clearSessionHistory() {
        if (_uiState.value.isSimulationMode) {
            _simSessions.value = emptyList()
            _uiState.update { it.copy(statusToastMessage = "Simulated session history cleared") }
        } else {
            viewModelScope.launch {
                repository.clearSessionHistory()
                _uiState.update { it.copy(statusToastMessage = "Session history cleared") }
            }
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
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(appUsageList = TelemetrySimulator.buildAppUsageList()) }
            return
        }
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
        runCatching {
            val apps = repository.collectAppUsage(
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
        }
    }

    fun refreshKernelNow() {
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(kernelSnapshot = TelemetrySimulator.buildKernelSnapshot(simTick)) }
            return
        }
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
            _uiState.update { it.copy(kernelSnapshot = kernel) }
        }
    }

    fun resetRootBatteryStats() {
        if (_uiState.value.isSimulationMode) {
            _uiState.update { it.copy(statusToastMessage = "Simulated batterystats reset") }
            return
        }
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
        if (_uiState.value.isSimulationMode) {
            _simSamples.value = TelemetrySimulator.buildInitialSamples()
            _uiState.update { it.copy(statusToastMessage = "Simulation waveform reset to 10% drain") }
        } else {
            viewModelScope.launch {
                repository.clearHistory()
                _uiState.update { it.copy(statusToastMessage = "Telemetry history cleared") }
            }
        }
    }

    fun toggleBackgroundMonitorService() {
        setKeepAliveBackground(!_uiState.value.isBgServiceRunning)
    }

    fun consumeStatusToast() {
        _uiState.update { it.copy(statusToastMessage = null) }
    }
}
