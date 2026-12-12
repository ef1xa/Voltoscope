package com.example.telemetry

import android.os.Build
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Detected peak platform discharge envelope for the device's SoC / chipset.
 * Used to size the High Drain Warning slider ceiling and provide a one-tap "Chipset Max" preset.
 */
data class ChipsetPowerSpec(
    val chipsetLabel: String = "Device SoC",
    val maxPowerWatts: Double = 15.0,
    val maxDrainMa: Int = 4000,
    val isDualCell: Boolean = false
)

object DevicePowerSpecProbe {

    /**
     * Resolves the phone's chipset identifier and estimates its peak total system discharge
     * draw (SoC + GPU + display + modem + PMIC) in Watts and milliamps for the detected battery topology.
     */
    fun detect(voltageMv: Int = 0): ChipsetPowerSpec {
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty().trim()
        } else {
            ""
        }
        val socMfg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.orEmpty().trim()
        } else {
            ""
        }
        val board = Build.BOARD.orEmpty().trim()
        val hardware = Build.HARDWARE.orEmpty().trim()
        val combined = "$socMfg $socModel $board $hardware".lowercase(Locale.US)
        val maxCpuMhz = readMaxCpuFreqMhz()

        val matched = matchKnownChipset(combined, socModel, maxCpuMhz)

        // Detect dual-cell series battery packs (nominal ~7.7V, reporting > 6000 mV)
        val isDualCell = voltageMv in 6000..11_000
        val nominalVolts = if (isDualCell) 7.7 else 3.85

        val rawMa = (matched.second / nominalVolts) * 1000.0
        val snappedMa = ((rawMa / 100.0).roundToInt() * 100).coerceIn(2500, 7500)

        return ChipsetPowerSpec(
            chipsetLabel = matched.first,
            maxPowerWatts = matched.second,
            maxDrainMa = snappedMa,
            isDualCell = isDualCell
        )
    }

    private fun matchKnownChipset(
        combinedLower: String,
        rawSocModel: String,
        maxCpuMhz: Int
    ): Pair<String, Double> {
        // Qualcomm Snapdragon 8-series & 7-series
        return when {
            combinedLower.contains("sm8850") -> "Snapdragon 8 Elite Gen 2" to 22.0
            combinedLower.contains("sm8750") || combinedLower.contains("pakala") || combinedLower.contains("sun") ->
                "Snapdragon 8 Elite" to 21.0
            combinedLower.contains("sm8735") -> "Snapdragon 8s Gen 4" to 18.5
            combinedLower.contains("sm8650") || combinedLower.contains("pineapple") || combinedLower.contains("lanai") ->
                "Snapdragon 8 Gen 3" to 19.5
            combinedLower.contains("sm8635") || combinedLower.contains("cliffs") ->
                "Snapdragon 8s Gen 3" to 17.0
            combinedLower.contains("sm8550") || combinedLower.contains("kalama") ->
                "Snapdragon 8 Gen 2" to 17.5
            combinedLower.contains("sm8475") || combinedLower.contains("cape") ->
                "Snapdragon 8+ Gen 1" to 17.0
            combinedLower.contains("sm8450") || combinedLower.contains("taro") ->
                "Snapdragon 8 Gen 1" to 17.5
            combinedLower.contains("sm8350") || combinedLower.contains("lahaina") ->
                "Snapdragon 888" to 16.0
            combinedLower.contains("sm8250") || combinedLower.contains("kona") ->
                "Snapdragon 865 / 870" to 15.0
            combinedLower.contains("sm7675") -> "Snapdragon 7+ Gen 3" to 15.0
            combinedLower.contains("sm7550") || combinedLower.contains("sm7475") ->
                "Snapdragon 7 Gen 3 / 7+ Gen 2" to 14.0
            combinedLower.contains("sm7") -> formatLabel(rawSocModel, "Snapdragon 7 Series") to 13.5
            combinedLower.contains("sm6") || combinedLower.contains("sm4") ->
                formatLabel(rawSocModel, "Snapdragon") to 11.5

            // MediaTek Dimensity
            combinedLower.contains("mt6991") -> "Dimensity 9400" to 21.0
            combinedLower.contains("mt6989") -> "Dimensity 9300" to 19.5
            combinedLower.contains("mt6985") -> "Dimensity 9200" to 17.5
            combinedLower.contains("mt6983") -> "Dimensity 9000" to 16.5
            combinedLower.contains("mt6899") -> "Dimensity 8400" to 16.0
            combinedLower.contains("mt6897") -> "Dimensity 8300" to 15.0
            combinedLower.contains("mt6895") -> "Dimensity 8100 / 8200" to 14.5
            combinedLower.contains("mt69") -> formatLabel(rawSocModel, "Dimensity 9000 Series") to 19.0
            combinedLower.contains("mt68") -> formatLabel(rawSocModel, "Dimensity") to 13.5

            // Samsung Exynos
            combinedLower.contains("s5e9955") || combinedLower.contains("exynos2500") ->
                "Exynos 2500" to 20.0
            combinedLower.contains("s5e9945") || combinedLower.contains("exynos2400") ->
                "Exynos 2400" to 19.0
            combinedLower.contains("s5e9925") || combinedLower.contains("exynos2200") ->
                "Exynos 2200" to 16.5
            combinedLower.contains("exynos2100") -> "Exynos 2100" to 15.5
            combinedLower.contains("s5e8845") || combinedLower.contains("exynos1480") ->
                "Exynos 1480" to 13.0
            combinedLower.contains("exynos") || combinedLower.contains("s5e") ->
                formatLabel(rawSocModel, "Exynos") to 14.5

            // Google Tensor
            combinedLower.contains("gs401") || combinedLower.contains("zumapro") ->
                "Tensor G4" to 16.5
            combinedLower.contains("gs301") || combinedLower.contains("zuma") ->
                "Tensor G3" to 16.0
            combinedLower.contains("gs201") -> "Tensor G2" to 14.5
            combinedLower.contains("gs101") -> "Tensor G1" to 14.5
            combinedLower.contains("tensor") -> formatLabel(rawSocModel, "Google Tensor") to 16.0

            // Fallback based on measured max CPU frequency
            else -> {
                val label = formatLabel(rawSocModel, Build.HARDWARE.ifBlank { "Device SoC" })
                val watts = when {
                    maxCpuMhz >= 3800 -> 21.0
                    maxCpuMhz >= 3200 -> 19.5
                    maxCpuMhz >= 2900 -> 17.5
                    maxCpuMhz >= 2500 -> 15.0
                    maxCpuMhz >= 2100 -> 13.0
                    else -> 12.0
                }
                label to watts
            }
        }
    }

    private fun formatLabel(socModel: String, fallback: String): String {
        val clean = socModel.trim()
        return if (clean.isNotEmpty() && !clean.equals("unknown", ignoreCase = true)) clean else fallback
    }

    private fun readMaxCpuFreqMhz(): Int {
        var highestKhz = 0L
        for (cpu in 0 until 12) {
            val file = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq")
            if (!file.exists()) continue
            val khz = runCatching { file.readText().trim().toLongOrNull() }.getOrNull() ?: continue
            if (khz > highestKhz) highestKhz = khz
        }
        return (highestKhz / 1000L).toInt()
    }
}
