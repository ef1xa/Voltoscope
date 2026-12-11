package com.example.telemetry

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class AppLogLevel(val tag: String) {
    INFO("INFO"),
    ROOT("ROOT"),
    TELEMETRY("DATA"),
    WARN("WARN"),
    ERROR("ERR")
}

data class AppLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: AppLogLevel,
    val category: String,
    val message: String
) {
    fun formatLine(): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
        return "[$time] [${level.tag}] [$category] $message"
    }
}

/**
 * In-app diagnostic logger recording root shell execution, thermal/sysfs probes,
 * Usage Access grants, foreground notification lifecycle, and alert triggers.
 */
object AppLogger {
    private const val MAX_ENTRIES = 300
    private val idCounter = AtomicLong(1L)

    @Volatile
    private var enabled: Boolean = true

    private val _entries = MutableStateFlow<List<AppLogEntry>>(emptyList())
    val entries: StateFlow<List<AppLogEntry>> = _entries.asStateFlow()

    fun setEnabled(isEnabled: Boolean) {
        enabled = isEnabled
    }

    fun isEnabled(): Boolean = enabled

    fun log(level: AppLogLevel, category: String, message: String) {
        if (!enabled) return
        val entry = AppLogEntry(
            id = idCounter.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = message
        )
        _entries.update { current ->
            (listOf(entry) + current).take(MAX_ENTRIES)
        }
    }

    fun info(category: String, message: String) = log(AppLogLevel.INFO, category, message)
    fun root(category: String, message: String) = log(AppLogLevel.ROOT, category, message)
    fun telemetry(category: String, message: String) = log(AppLogLevel.TELEMETRY, category, message)
    fun warn(category: String, message: String) = log(AppLogLevel.WARN, category, message)
    fun error(category: String, message: String) = log(AppLogLevel.ERROR, category, message)

    fun clear() {
        _entries.value = emptyList()
        if (enabled) {
            info("Logger", "Diagnostic log cleared")
        }
    }

    fun exportText(): String {
        val snapshot = _entries.value.asReversed()
        if (snapshot.isEmpty()) return "VoltScope Diagnostic Log (empty)"
        return buildString {
            appendLine("=== VoltScope App Log (${snapshot.size} entries) ===")
            snapshot.forEach { appendLine(it.formatLine()) }
        }
    }
}
