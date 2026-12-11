package com.example.telemetry

import com.example.data.TelemetrySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Root-powered hardware charging switch & bypass controller.
 * Probes standard Android / Qualcomm / MediaTek / Pixel / OnePlus / Xiaomi / Samsung kernel
 * charging control sysfs nodes, automatically enforcing % limits and thermal pause with hysteresis.
 */
class ChargingController(
    private val rootShell: RootShellExecutor
) {
    private data class SwitchSpec(
        val path: String,
        val label: String,
        val enableValue: String,
        val disableValue: String,
        val isBypass: Boolean
    )

    // Ordered by preference: true bypass / clean charging_enabled nodes first
    private val knownSwitches = listOf(
        SwitchSpec("/sys/class/power_supply/battery/input_suspend", "battery/input_suspend (Bypass)", "0", "1", true),
        SwitchSpec("/sys/class/qcom-battery/input_suspend", "qcom-battery/input_suspend (Bypass)", "0", "1", true),
        SwitchSpec("/sys/class/power_supply/usb/input_suspend", "usb/input_suspend (Bypass)", "0", "1", true),
        SwitchSpec("/sys/class/power_supply/battery/charging_enabled", "battery/charging_enabled", "1", "0", false),
        SwitchSpec("/sys/class/power_supply/battery/battery_charging_enabled", "battery/battery_charging_enabled", "1", "0", false),
        SwitchSpec("/sys/class/power_supply/battery/charge_disable", "battery/charge_disable", "0", "1", false),
        SwitchSpec("/sys/class/power_supply/battery/mmi_charging_enable", "battery/mmi_charging_enable", "1", "0", false),
        SwitchSpec("/sys/class/power_supply/battery/batt_slate_mode", "battery/batt_slate_mode (Bypass)", "0", "1", true),
        SwitchSpec("/sys/class/power_supply/battery/store_mode", "battery/store_mode", "0", "1", false),
        SwitchSpec("/sys/class/power_supply/main/charging_enabled", "main/charging_enabled", "1", "0", false),
        SwitchSpec("/sys/class/power_supply/dc/input_suspend", "dc/input_suspend (Bypass)", "0", "1", true)
    )

    @Volatile
    private var detectedSwitch: SwitchSpec? = null

    @Volatile
    private var hasProbed: Boolean = false

    @Volatile
    private var pausedByVoltScope: Boolean = false

    suspend fun probeSwitchNode(): ChargingControlState = withContext(Dispatchers.IO) {
        val checkScript = buildString {
            for (spec in knownSwitches) {
                append("[ -e \"${spec.path}\" ] && echo \"FOUND|${spec.path}|\" && cat \"${spec.path}\" 2>/dev/null && break\n")
            }
            append("true")
        }
        val res = rootShell.execSu(checkScript, timeoutMs = 3000L)
        hasProbed = true

        val foundLine = res.stdout.lineSequence().firstOrNull { it.startsWith("FOUND|") }
        if (foundLine != null) {
            val foundPath = foundLine.split("|").getOrNull(1)?.trim().orEmpty()
            val spec = knownSwitches.firstOrNull { it.path == foundPath }
            if (spec != null) {
                detectedSwitch = spec
                val currentVal = res.stdout.lineSequence()
                    .dropWhile { !it.startsWith("FOUND|") }
                    .drop(1)
                    .firstOrNull()
                    ?.trim()
                    .orEmpty()
                val currentlyPaused = currentVal == spec.disableValue
                if (currentlyPaused) pausedByVoltScope = true
                val newState = ChargingControlState(
                    isSupported = true,
                    activeNodePath = spec.path,
                    activeNodeLabel = spec.label,
                    isBypassNode = spec.isBypass,
                    isChargingPaused = currentlyPaused,
                    pauseReason = if (currentlyPaused) "Paused by kernel switch" else "",
                    lastUpdatedMs = System.currentTimeMillis()
                )
                _state.value = newState
                AppLogger.root("ChargeCtrl", "Detected charging switch: ${spec.path} (current=$currentVal)")
                return@withContext newState
            }
        }

        detectedSwitch = null
        val unsupported = ChargingControlState(
            isSupported = false,
            activeNodePath = "",
            activeNodeLabel = "No writable charging switch found",
            lastUpdatedMs = System.currentTimeMillis()
        )
        _state.value = unsupported
        unsupported
    }

    suspend fun setChargingPaused(paused: Boolean, reason: String): Boolean = withContext(Dispatchers.IO) {
        if (!hasProbed) probeSwitchNode()
        val spec = detectedSwitch ?: return@withContext false
        val targetVal = if (paused) spec.disableValue else spec.enableValue
        val cmd = """
            chmod 644 "${spec.path}" 2>/dev/null || true
            echo "$targetVal" > "${spec.path}" 2>/dev/null
            cat "${spec.path}" 2>/dev/null
        """.trimIndent()
        val res = rootShell.execSu(cmd, timeoutMs = 3000L)
        val readback = res.stdout.trim().lineSequence().lastOrNull()?.trim().orEmpty()
        val success = readback == targetVal || res.isSuccess
        if (success) {
            pausedByVoltScope = paused
            _state.value = _state.value.copy(
                isChargingPaused = paused,
                pauseReason = if (paused) reason else "",
                lastUpdatedMs = System.currentTimeMillis()
            )
            AppLogger.root(
                "ChargeCtrl",
                if (paused) "Charging PAUSED ($reason) via ${spec.label} = $targetVal"
                else "Charging RESUMED ($reason) via ${spec.label} = $targetVal"
            )
        } else {
            AppLogger.warn("ChargeCtrl", "Failed to write $targetVal to ${spec.path} (readback='$readback')")
        }
        success
    }

    /**
     * Automatically evaluates % cap, thermal auto-pause, and manual bypass on every telemetry tick.
     * Uses 5% SoC and 3°C thermal hysteresis to avoid rapid charge-relay cycling.
     */
    suspend fun evaluateAutoControl(
        snapshot: BatterySnapshot,
        settings: TelemetrySettings,
        useRoot: Boolean
    ) {
        if (!useRoot) return
        val anyControlEnabled = settings.rootChargeLimitEnabled || settings.manualChargePause || pausedByVoltScope
        if (!anyControlEnabled) return

        if (!hasProbed) {
            probeSwitchNode()
        }
        val spec = detectedSwitch ?: return

        val isPluggedIn = snapshot.pluggedSource != "Battery" || snapshot.isCharging

        // If unplugged, always re-enable charging switch so the next plug-in charges normally
        if (!isPluggedIn) {
            if (pausedByVoltScope) {
                setChargingPaused(false, "Charger unplugged")
            }
            return
        }

        // Manual bypass / pause takes top priority while plugged in
        if (settings.manualChargePause) {
            if (!pausedByVoltScope) {
                setChargingPaused(true, if (spec.isBypass) "Manual Bypass Active" else "Manually Paused")
            }
            return
        }

        // If auto limit was disabled by user, restore charging immediately
        if (!settings.rootChargeLimitEnabled) {
            if (pausedByVoltScope) {
                setChargingPaused(false, "Auto limit disabled")
            }
            return
        }

        val limitPct = settings.rootChargeLimitPercent.coerceIn(50, 95)
        val resumePct = (limitPct - 5).coerceAtLeast(30)
        val thermalHit = settings.rootThermalChargePauseEnabled && snapshot.temperatureC >= settings.rootThermalPauseTempC
        val thermalCool = !settings.rootThermalChargePauseEnabled || snapshot.temperatureC <= (settings.rootThermalPauseTempC - 3.0)

        if (!pausedByVoltScope) {
            when {
                thermalHit -> setChargingPaused(
                    true,
                    "Thermal pause (${String.format("%.1f", snapshot.temperatureC)}°C ≥ ${settings.rootThermalPauseTempC.toInt()}°C)"
                )
                snapshot.levelPercent >= limitPct -> setChargingPaused(
                    true,
                    "Limit reached (${snapshot.levelPercent}% ≥ $limitPct%)"
                )
            }
        } else {
            if (snapshot.levelPercent <= resumePct && thermalCool) {
                setChargingPaused(false, "Resumed at ${snapshot.levelPercent}% (≤ $resumePct%)")
            }
        }
    }

    companion object {
        private val _state = MutableStateFlow(ChargingControlState())
        val state: StateFlow<ChargingControlState> = _state.asStateFlow()
    }
}
