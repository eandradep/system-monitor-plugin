package dev.eandrade.sysmonitor

import com.intellij.util.concurrency.AppExecutorUtil
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Checks for the local Ollama runtime and the model names exposed by `ollama list`. */
internal object OllamaStatusReader {
    private const val REFRESH_INTERVAL_SECONDS = 30L
    private const val PROCESS_TIMEOUT_SECONDS = 5L
    @Volatile private var status: OllamaStatus? = null
    @Volatile private var refreshInProgress = false
    private var lastRefreshAtNanos = 0L

    fun current(): OllamaStatus? {
        refreshIfDue()
        return status
    }

    @Synchronized
    private fun refreshIfDue() {
        val now = System.nanoTime()
        if (refreshInProgress || now - lastRefreshAtNanos < TimeUnit.SECONDS.toNanos(REFRESH_INTERVAL_SECONDS)) return
        refreshInProgress = true
        lastRefreshAtNanos = now
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                status = readStatus()
            } catch (_: Exception) {
                status = null
            } finally {
                refreshInProgress = false
            }
        }
    }

    private fun readStatus(): OllamaStatus {
        val executable = findOllamaExecutable()
            ?: return OllamaStatus(installed = false, serviceAvailable = false, models = emptyList())
        val process = try {
            ProcessBuilder(executable.toString(), "list")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (_: Exception) {
            return OllamaStatus(installed = false, serviceAvailable = false, models = emptyList())
        }
        val watchdog: ScheduledFuture<*> = AppExecutorUtil.getAppScheduledExecutorService()
            .schedule({ process.destroyForcibly() }, PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val finished = process.waitFor(1, TimeUnit.SECONDS)
            if (!finished || process.exitValue() != 0) {
                return OllamaStatus(installed = true, serviceAvailable = false, models = emptyList())
            }
            return OllamaStatus(installed = true, serviceAvailable = true, models = SystemStats.parseOllamaModels(output))
        } finally {
            watchdog.cancel(false)
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
            }
        }
    }

    private fun findOllamaExecutable(): Path? {
        val pathCandidates = System.getenv("PATH").orEmpty()
            .split(System.getProperty("path.separator"))
            .filter(String::isNotBlank)
            .map { Paths.get(it).resolve("ollama") }
        val home = Paths.get(System.getProperty("user.home"))
        val candidates = pathCandidates + listOf(
            home.resolve(".local/bin/ollama"),
            Paths.get("/usr/local/bin/ollama"),
            Paths.get("/usr/bin/ollama"),
        )
        return candidates.firstOrNull(Files::isExecutable)
    }
}
