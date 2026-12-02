package dev.eandrade.sysmonitor

import com.google.gson.JsonParser
import com.intellij.util.concurrency.AppExecutorUtil
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Reads account quota through Codex's local JSON-RPC app server; it never reads Codex credentials. */
internal object CodexUsageReader {
    private const val REFRESH_INTERVAL_SECONDS = 60L
    private const val PROCESS_TIMEOUT_SECONDS = 20L
    @Volatile private var usage: CodexUsage? = null
    @Volatile private var refreshInProgress = false
    private var lastRefreshAtNanos = 0L

    fun current(): CodexUsage? {
        refreshIfDue()
        return usage
    }

    fun isInstalled(): Boolean = findCodexExecutable() != null

    @Synchronized
    private fun refreshIfDue() {
        val now = System.nanoTime()
        if (refreshInProgress || now - lastRefreshAtNanos < TimeUnit.SECONDS.toNanos(REFRESH_INTERVAL_SECONDS)) return
        refreshInProgress = true
        lastRefreshAtNanos = now
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                usage = readUsage()
            } catch (_: Exception) {
                usage = null
            } finally {
                refreshInProgress = false
            }
        }
    }

    private fun readUsage(): CodexUsage? {
        val executable = findCodexExecutable() ?: return null
        val process = try {
            ProcessBuilder(executable.toString(), "app-server", "--listen", "stdio://")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (_: Exception) {
            return null
        }
        val watchdog: ScheduledFuture<*> = AppExecutorUtil.getAppScheduledExecutorService()
            .schedule({ process.destroyForcibly() }, PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        val reader = BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8))
        val writer = OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8)
        try {
            writeMessage(writer, """{"method":"initialize","id":0,"params":{"clientInfo":{"name":"system-monitor-gauges","title":"System Monitor","version":"1.0.1"},"capabilities":{"experimentalApi":false}}}""")
            if (readResponse(reader, "0") == null) return null
            writeMessage(writer, """{"method":"initialized","params":{}}""")
            writeMessage(writer, """{"method":"account/rateLimits/read","id":1,"params":{}}""")
            val response = readResponse(reader, "1") ?: return null
            return SystemStats.parseCodexUsage(response)
        } finally {
            watchdog.cancel(false)
            runCatching { writer.close() }
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
            }
            runCatching { reader.close() }
        }
    }

    private fun findCodexExecutable(): Path? {
        val pathCandidates = System.getenv("PATH").orEmpty()
            .split(System.getProperty("path.separator"))
            .filter(String::isNotBlank)
            .map { Paths.get(it).resolve("codex") }
        val home = Paths.get(System.getProperty("user.home"))
        val commonCandidates = listOf(home.resolve(".local/bin/codex"), home.resolve(".volta/bin/codex"))
        val nvmCandidates = home.resolve(".nvm/versions/node").takeIf(Files::isDirectory)?.let { root ->
            Files.list(root).use { versions ->
                versions.filter(Files::isDirectory).map { it.resolve("bin/codex") }.toList()
            }
        }.orEmpty()
        return (pathCandidates + commonCandidates + nvmCandidates).firstOrNull(Files::isExecutable)
    }

    private fun writeMessage(writer: OutputStreamWriter, message: String) {
        writer.write(message)
        writer.write("\n")
        writer.flush()
    }

    private fun readResponse(reader: BufferedReader, id: String): String? {
        while (true) {
            val line = reader.readLine() ?: return null
            val message = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: continue
            if (message.get("id")?.asString == id) return line
        }
    }
}
