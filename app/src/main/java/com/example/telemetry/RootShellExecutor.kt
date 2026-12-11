package com.example.telemetry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

/**
 * Power-efficient root shell executor that keeps a single persistent `su` session alive
 * (eliminating per-sample process forks on Magisk / KernelSU) with strict per-command
 * timeouts and automatic recovery if the session closes.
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
            closePersistentSession()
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
        withContext(Dispatchers.IO) {
            shellMutex.withLock {
                execInPersistentSession(command, timeoutMs)
            }
        }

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

    companion object {
        private val shellMutex = Mutex()
        private val commandCounter = AtomicLong(0L)
        private val readerExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "VoltScope-SuReader").apply { isDaemon = true }
        }

        @Volatile
        private var persistentProcess: Process? = null
        @Volatile
        private var persistentWriter: BufferedWriter? = null
        @Volatile
        private var persistentReader: BufferedReader? = null

        private fun ensureSessionOpen(): Boolean {
            val proc = persistentProcess
            if (proc != null && isProcessAlive(proc) && persistentWriter != null && persistentReader != null) {
                return true
            }
            closePersistentSession()
            return try {
                val p = ProcessBuilder("su")
                    .redirectErrorStream(true)
                    .start()
                persistentProcess = p
                persistentWriter = BufferedWriter(OutputStreamWriter(p.outputStream))
                persistentReader = BufferedReader(InputStreamReader(p.inputStream))
                true
            } catch (_: Exception) {
                closePersistentSession()
                false
            }
        }

        private fun isProcessAlive(process: Process): Boolean {
            return try {
                process.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        }

        fun closePersistentSession() {
            runCatching { persistentWriter?.write("exit\n") }
            runCatching { persistentWriter?.flush() }
            runCatching { persistentWriter?.close() }
            runCatching { persistentReader?.close() }
            runCatching { persistentProcess?.destroy() }
            persistentWriter = null
            persistentReader = null
            persistentProcess = null
        }

        private fun execInPersistentSession(command: String, timeoutMs: Long): ShellResult {
            if (!ensureSessionOpen()) {
                return ShellResult(-1, "", "Unable to start su shell")
            }
            val writer = persistentWriter ?: return ShellResult(-1, "", "Shell stream unavailable")
            val reader = persistentReader ?: return ShellResult(-1, "", "Shell reader unavailable")

            val token = "__VS_DONE_${commandCounter.incrementAndGet()}__"
            return try {
                writer.write(command)
                writer.newLine()
                writer.write("echo \"${token}:\$?\"")
                writer.newLine()
                writer.flush()

                val future = readerExecutor.submit(Callable<Pair<Int, String>> {
                    val output = StringBuilder()
                    var exitCode = 0
                    while (true) {
                        val line = reader.readLine() ?: return@Callable (-1 to output.toString())
                        if (line.startsWith(token)) {
                            exitCode = line.substringAfter(":", "0").trim().toIntOrNull() ?: 0
                            break
                        }
                        output.appendLine(line)
                    }
                    exitCode to output.toString()
                })

                val (code, out) = future.get(timeoutMs, TimeUnit.MILLISECONDS)
                if (code == -1) {
                    closePersistentSession()
                    ShellResult(-1, out, "Root shell closed unexpectedly")
                } else {
                    ShellResult(code, out, "")
                }
            } catch (_: TimeoutException) {
                closePersistentSession()
                ShellResult(-2, "", "Timeout")
            } catch (e: Exception) {
                closePersistentSession()
                ShellResult(-1, "", e.message ?: "Root command failed")
            }
        }
    }
}
