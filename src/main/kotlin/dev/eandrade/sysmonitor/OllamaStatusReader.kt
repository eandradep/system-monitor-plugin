package dev.eandrade.sysmonitor

import com.intellij.util.concurrency.AppExecutorUtil
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class OllamaModelDetails(
    val size: String? = null,
    val processor: String? = null,
    val context: String? = null,
    val loaded: Boolean? = null,
)

/** Reads the local inventory and optional runtime details without blocking Swing. */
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
        val inventory = runOllama(executable, "list")
            ?: return OllamaStatus(installed = true, serviceAvailable = false, models = emptyList())
        val models = SystemStats.parseOllamaModels(inventory)
        val running = if (models.isEmpty()) null else runOllama(executable, "ps")
        return OllamaStatus(true, true, models, parseDetails(inventory, running))
    }

    private val sizePattern = Regex("""^\S+\s+\S+\s+(\d+(?:[.,]\d+)?\s*[KMGTPE]?i?B)\b""", RegexOption.IGNORE_CASE)
    private val processorPattern = Regex("""(?:\d+(?:/\d+)?%\s+)?(?:CPU/GPU|GPU/CPU|CPU|GPU)\b""")
    private val whitespace = Regex("""\s+""")

    internal fun parseDetails(inventory: String, running: String?): Map<String, OllamaModelDetails> {
        val header = running?.lineSequence()?.firstOrNull()?.trim()?.split(whitespace).orEmpty()
        val processes = running?.takeIf { header.firstOrNull() == "NAME" && "PROCESSOR" in header }
            ?.lineSequence()?.drop(1)?.map(String::trim)?.filter(String::isNotEmpty)
            ?.associateBy { it.split(whitespace, limit = 2).first() }
        return inventory.lineSequence().drop(1).map(String::trim).filter(String::isNotEmpty).associate { row ->
            val name = row.split(whitespace, limit = 2).first()
            val fields = processes?.get(name)?.removePrefix(name).orEmpty()
            val processor = processorPattern.find(fields)
            val context = if ("CONTEXT" in header && processor != null) {
                fields.substring(processor.range.last + 1).trim().split(whitespace, limit = 2).first()
                    .toIntOrNull()?.takeIf { it > 0 }?.toString()
            } else null
            name to OllamaModelDetails(
                size = sizePattern.find(row)?.groupValues?.get(1),
                processor = processor?.value,
                context = context,
                loaded = processes?.containsKey(name),
            )
        }
    }

    private fun runOllama(executable: Path, command: String): String? = try {
        val process = ProcessBuilder(executable.toString(), command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val watchdog: ScheduledFuture<*> = AppExecutorUtil.getAppScheduledExecutorService()
            .schedule({ process.destroyForcibly() }, PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            output.takeIf { process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0 }
        } finally {
            watchdog.cancel(false)
            if (process.isAlive) process.destroyForcibly()
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    } catch (_: java.io.IOException) {
        null
    }

    private fun findOllamaExecutable(): Path? {
        val binary = if (java.io.File.separatorChar == '\\') "ollama.exe" else "ollama"
        val pathCandidates = System.getenv("PATH").orEmpty()
            .split(System.getProperty("path.separator"))
            .filter(String::isNotBlank)
            .map { Paths.get(it).resolve(binary) }
        val home = Paths.get(System.getProperty("user.home"))
        val candidates = pathCandidates + listOf(
            home.resolve(".local/bin/ollama"),
            home.resolve("AppData/Local/Programs/Ollama/ollama.exe"),
            Paths.get("/opt/homebrew/bin/ollama"),
            Paths.get("/usr/local/bin/ollama"),
            Paths.get("/usr/bin/ollama"),
        )
        return candidates.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }
    }
}
