package dev.eandrade.sysmonitor

import com.google.gson.JsonParser
import com.intellij.util.concurrency.AppExecutorUtil
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Refreshes Antigravity quotas from its local CLI, even when no interactive session is open. */
internal object AntigravityUsageReader {
    private const val REFRESH_INTERVAL_MINUTES = 5L
    private const val PROCESS_TIMEOUT_SECONDS = 45L
    @Volatile private var usage: AntigravityUsage? = null
    @Volatile private var refreshInProgress = false
    private var lastRefreshAtNanos = 0L

    fun current(): AntigravityUsage? {
        refreshIfDue()
        val cached = SystemStats.antigravityUsageFromCache()
        return listOfNotNull(usage, cached).maxByOrNull { it.updatedAt ?: 0L }
    }

    fun isInstalled(): Boolean = findAgyExecutable() != null ||
        Files.isRegularFile(Paths.get(System.getProperty("user.home"), ".gemini", "antigravity-cli", "settings.json")) ||
        Files.isRegularFile(Paths.get(System.getProperty("user.home"), ".cache", "system-monitor", "antigravity-usage.json"))

    @Synchronized
    private fun refreshIfDue() {
        val now = System.nanoTime()
        if (refreshInProgress || now - lastRefreshAtNanos < TimeUnit.MINUTES.toNanos(REFRESH_INTERVAL_MINUTES)) return
        refreshInProgress = true
        lastRefreshAtNanos = now
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                readUsage()?.let { usage = it }
            } catch (_: Exception) {
                // Keep the last successful snapshot and fall back to the status line cache.
            } finally {
                refreshInProgress = false
            }
        }
    }

    private fun readUsage(): AntigravityUsage? {
        val executable = findAgyExecutable() ?: return null
        val process = try {
            ProcessBuilder(executable.toString(), "-p", "/usage", "--output-format", "json")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (_: Exception) {
            return null
        }
        val watchdog: ScheduledFuture<*> = AppExecutorUtil.getAppScheduledExecutorService()
            .schedule({ process.destroyForcibly() }, PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return null
            val result = runCatching { JsonParser.parseString(output).asJsonObject }.getOrNull() ?: return null
            if (result.get("status")?.asString != "SUCCESS") return null
            val report = result.get("response")?.takeUnless { it.isJsonNull }?.asString ?: return null
            return SystemStats.parseAntigravityUsageReport(report)
        } finally {
            watchdog.cancel(false)
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
            }
        }
    }

    private fun findAgyExecutable(): Path? {
        val pathCandidates = System.getenv("PATH").orEmpty()
            .split(System.getProperty("path.separator"))
            .filter(String::isNotBlank)
            .map { Paths.get(it).resolve("agy") }
        val home = Paths.get(System.getProperty("user.home"))
        return (pathCandidates + home.resolve(".local/bin/agy"))
            .firstOrNull(Files::isExecutable)
    }
}
