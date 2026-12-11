package com.example.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object FormatUtils {
    private val timeSecFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val timeMinFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val dateTimeFmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)

    fun formatDateTimeShort(epochMs: Long): String = synchronized(dateTimeFmt) {
        if (epochMs <= 0L) "--" else dateTimeFmt.format(Date(epochMs))
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0s"
        val totalSec = ms / 1000L
        val days = totalSec / 86_400L
        val hours = (totalSec % 86_400L) / 3_600L
        val mins = (totalSec % 3_600L) / 60L
        val secs = totalSec % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${mins}m"
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", b / 1_073_741_824.0)
            b >= 1_048_576L -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
            b >= 1_024L -> String.format(Locale.US, "%.1f KB", b / 1_024.0)
            else -> "$b B"
        }
    }

    fun formatSignedMa(ma: Double): String {
        val sign = if (ma > 0.5) "+" else ""
        return String.format(Locale.US, "%s%.0f mA", sign, ma)
    }

    fun formatSignedAmps(amps: Double): String {
        val sign = if (amps > 0.0005) "+" else ""
        return String.format(Locale.US, "%s%.3f A", sign, amps)
    }

    fun formatVolts(volts: Double): String =
        String.format(Locale.US, "%.3f V", volts)

    fun formatSignedWatts(watts: Double): String {
        val sign = if (watts > 0.005) "+" else ""
        return String.format(Locale.US, "%s%.2f W", sign, watts)
    }

    fun formatAbsWatts(watts: Double): String =
        String.format(Locale.US, "%.2f W", abs(watts))

    fun formatRatePercentPerHr(rate: Double): String {
        val sign = if (rate > 0.05) "+" else ""
        return String.format(Locale.US, "%s%.1f%%/h", sign, rate)
    }

    fun formatTemp(tempC: Double): String =
        String.format(Locale.US, "%.1f°C", tempC)

    fun formatMah(mah: Double): String = when {
        mah >= 100.0 -> String.format(Locale.US, "%.0f mAh", mah)
        mah >= 10.0 -> String.format(Locale.US, "%.1f mAh", mah)
        else -> String.format(Locale.US, "%.2f mAh", mah)
    }

    fun formatTimeSec(epochMs: Long): String = synchronized(timeSecFmt) {
        if (epochMs <= 0L) "--:--:--" else timeSecFmt.format(Date(epochMs))
    }

    fun formatTimeMin(epochMs: Long): String = synchronized(timeMinFmt) {
        if (epochMs <= 0L) "--:--" else timeMinFmt.format(Date(epochMs))
    }

    fun formatThroughputKbps(kbps: Double): String = when {
        kbps >= 1024.0 -> String.format(Locale.US, "%.2f MB/s", kbps / 1024.0)
        kbps >= 1.0 -> String.format(Locale.US, "%.1f KB/s", kbps)
        else -> "0.0 KB/s"
    }
}
