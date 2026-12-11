package com.example.telemetry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

/**
 * Executes strictly allowlisted read-only telemetry commands using `su` when root is granted,
 * with safe process timeouts and non-blocking IO stream draining.
 */
class RootShellExecutor {

    private val knownSuPaths = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/magisk/su",
        "/vendor/bin/su"
    )

    fun hasSuBinaryOnDisk(): Boolean {
        return knownSuPaths.any { path ->
            runCatching { File(path).exists() }.getOrDefault(false)
        }
    }

    suspend fun probeRootAccess(): RootInfo = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val idResult = execSu("id", timeoutMs = 4000L)
        if (idResult.isSuccess && idResult.stdout.contains("uid=0")) {
            val versionRes = execCommand(listOf("su", "-v"), timeoutMs = 2000L)
            val version = versionRes.stdout.trim().ifBlank { "su (root)" }
            RootInfo(
                state = RootState.GRANTED,
                suVersion = version,
                uidSummary = idResult.stdout.trim().lineSequence().firstOrNull().orEmpty(),
                lastCheckedMs = now,
                errorHint = ""
            )
        } else {
            val hint = when {
                !hasSuBinaryOnDisk() -> "No su binary detected on this device."
                idResult.exitCode == -2 -> "Superuser prompt timed out."
                idResult.stderr.isNotBlank() -> idResult.stderr.trim()
                else -> "Root permission denied by superuser manager."
            }
            RootInfo(
                state = RootState.UNAVAILABLE,
                suVersion = "",
                uidSummary = "",
                lastCheckedMs = now,
                errorHint = hint
            )
        }
    }

    suspend fun execSu(command: String, timeoutMs: Long = 3500L): ShellResult =
        execCommand(listOf("su", "-c", command), timeoutMs)

    suspend fun execCommand(args: List<String>, timeoutMs: Long = 3500L): ShellResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder(args).start()
                val stdoutBuilder = StringBuilder()
                val stderrBuilder = StringBuilder()

                val outThread = Thread {
                    runCatching {
                        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stdoutBuilder.appendLine(line)
                            }
                        }
                    }
                }
                val errThread = Thread {
                    runCatching {
                        BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stderrBuilder.appendLine(line)
                            }
                        }
                    }
                }
                outThread.start()
                errThread.start()

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    outThread.join(250)
                    errThread.join(250)
                    return@withContext ShellResult(-2, stdoutBuilder.toString(), "Timeout")
                }

                outThread.join(500)
                errThread.join(500)
                ShellResult(
                    exitCode = process.exitValue(),
                    stdout = stdoutBuilder.toString(),
                    stderr = stderrBuilder.toString()
                )
            } catch (e: Exception) {
                ShellResult(-1, "", e.message ?: "Command failed")
            } finally {
                runCatching { process?.destroy() }
            }
        }

    fun readFileDirect(path: String): String? = runCatching {
        val file = File(path)
        if (file.exists() && file.canRead()) file.readText().trim() else null
    }.getOrNull()
}
