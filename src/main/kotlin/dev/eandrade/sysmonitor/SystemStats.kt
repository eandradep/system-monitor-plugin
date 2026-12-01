package dev.eandrade.sysmonitor

import com.sun.management.OperatingSystemMXBean
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.streams.asSequence

data class GpuStats(
    val id: String,
    val index: Int,
    val name: String,
    val utilizationPercent: Int,
    val memoryUsedMiB: Long,
    val memoryTotalMiB: Long,
)

data class NetworkStats(val receivedBytesPerSecond: Long, val transmittedBytesPerSecond: Long)

data class ClaudeUsageWindow(val usedPercent: Int, val resetsAt: Long?) {
    val remainingPercent: Int get() = 100 - usedPercent
}

data class ClaudeUsage(val fiveHour: ClaudeUsageWindow?, val sevenDay: ClaudeUsageWindow?)

data class MonitorSnapshot(
    val cpuPercent: Int,
    val ramPercent: Int,
    val network: NetworkStats,
    val gpus: List<GpuStats>,
    val claudeUsage: ClaudeUsage? = null,
)

/** Linux system metrics. Unsupported or unavailable readings are reported as -1. */
object SystemStats {
    private val os = ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean
    private var previousNetworkCounters = emptyMap<String, NetworkCounters>()
    private var previousNetworkAtNanos = 0L

    private data class NetworkCounters(val received: Long, val transmitted: Long)

    fun snapshot(): MonitorSnapshot = MonitorSnapshot(cpu(), ram(), network(), gpus(), claudeUsage())

    internal fun parseClaudeUsage(json: String): ClaudeUsage? {
        fun window(name: String): ClaudeUsageWindow? {
            val body = Regex("\\\"" + Regex.escape(name) + "\\\"\\s*:\\s*\\{([^}]*)}").find(json)
                ?.groupValues?.get(1) ?: return null
            val used = Regex("\\\"used_percentage\\\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)")
                .find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()?.coerceIn(0, 100) ?: return null
            val reset = Regex("\\\"resets_at\\\"\\s*:\\s*(?:\\\"([^\\\"]+)\\\"|([0-9]+))")
                .find(body)?.let { match ->
                    match.groupValues[1].takeIf(String::isNotEmpty)?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
                        ?: match.groupValues[2].toLongOrNull()
                }
            return ClaudeUsageWindow(used, reset)
        }
        val usage = ClaudeUsage(window("five_hour"), window("seven_day"))
        return usage.takeIf { it.fiveHour != null || it.sevenDay != null }
    }

    private fun claudeUsage(): ClaudeUsage? {
        val path = Paths.get(System.getProperty("user.home"), ".cache", "system-monitor", "claude-usage.json")
        return try {
            if (!Files.isRegularFile(path)) null else parseClaudeUsage(Files.readString(path))
        } catch (_: Exception) {
            null
        }
    }

    fun cpu(): Int = os?.cpuLoad?.takeIf { it >= 0 }?.let { (it * 100).toInt().coerceIn(0, 100) } ?: -1

    fun ram(): Int {
        return try {
            val values = File("/proc/meminfo").readLines().mapNotNull { line ->
                val parts = line.split(Regex(":\\s*"), limit = 2)
                val value = parts.getOrNull(1)?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull()
                if (parts.size == 2 && value != null) parts[0] to value else null
            }.toMap()
            val total = values["MemTotal"]
            val available = values["MemAvailable"]
            if (total != null && total > 0 && available != null) {
                (100 - available * 100 / total).toInt().coerceIn(0, 100)
            } else physicalRam()
        } catch (_: Exception) {
            physicalRam()
        }
    }

    @Synchronized
    private fun network(): NetworkStats {
        val current = try {
            File("/proc/net/dev").readLines().drop(2).mapNotNull { line ->
                val parts = line.split(":", limit = 2)
                val name = parts.firstOrNull()?.trim() ?: return@mapNotNull null
                if (name == "lo" || parts.size != 2) return@mapNotNull null
                val counters = parts[1].trim().split(Regex("\\s+"))
                val received = counters.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                val transmitted = counters.getOrNull(8)?.toLongOrNull() ?: return@mapNotNull null
                name to NetworkCounters(received, transmitted)
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }

        val now = System.nanoTime()
        val elapsed = now - previousNetworkAtNanos
        var receivedDelta = 0L
        var transmittedDelta = 0L
        current.forEach { (name, counters) ->
            previousNetworkCounters[name]?.let { previous ->
                receivedDelta += (counters.received - previous.received).coerceAtLeast(0)
                transmittedDelta += (counters.transmitted - previous.transmitted).coerceAtLeast(0)
            }
        }
        previousNetworkCounters = current
        previousNetworkAtNanos = now
        if (elapsed <= 0) return NetworkStats(0, 0)
        val seconds = elapsed / 1_000_000_000.0
        return NetworkStats((receivedDelta / seconds).toLong(), (transmittedDelta / seconds).toLong())
    }

    private fun gpus(): List<GpuStats> = amdGpus() + intelGpus() + nvidiaGpus()

    internal fun amdGpus(drmRoot: Path = Paths.get("/sys/class/drm")): List<GpuStats> {
        if (!Files.isDirectory(drmRoot)) return emptyList()
        return try {
            Files.list(drmRoot).use { cards ->
                cards.asSequence()
                    .filter { it.fileName.toString().matches(Regex("card\\d+")) }
                    .sortedBy { it.fileName.toString() }
                    .mapNotNull { card ->
                        val device = card.resolve("device")
                        val vendor = readSysfs(device.resolve("vendor"))
                        if (!vendor.equals("0x1002", ignoreCase = true)) return@mapNotNull null

                        val index = card.fileName.toString().removePrefix("card").toIntOrNull()
                            ?: return@mapNotNull null
                        val name = readSysfs(device.resolve("product_name"))
                            ?.takeIf { it.isNotBlank() }
                            ?: "AMD GPU " + index
                        val vramTotalBytes = readSysfs(device.resolve("mem_info_vram_total"))?.toLongOrNull() ?: 0L
                        GpuStats(
                            id = "amd-card" + index,
                            index = index,
                            name = name,
                            utilizationPercent = readSysfs(device.resolve("gpu_busy_percent"))
                                ?.toIntOrNull()?.coerceIn(0, 100) ?: -1,
                            memoryUsedMiB = readSysfs(device.resolve("mem_info_vram_used"))
                                ?.toLongOrNull()?.div(1024 * 1024) ?: -1,
                            memoryTotalMiB = if (vramTotalBytes > 0) vramTotalBytes / (1024 * 1024) else -1,
                        )
                    }
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun intelGpus(drmRoot: Path = Paths.get("/sys/class/drm")): List<GpuStats> {
        if (!Files.isDirectory(drmRoot)) return emptyList()
        return try {
            Files.list(drmRoot).use { cards ->
                cards.asSequence()
                    .filter { it.fileName.toString().matches(Regex("card\\d+")) }
                    .sortedBy { it.fileName.toString() }
                    .mapNotNull { card ->
                        val device = card.resolve("device")
                        if (!readSysfs(device.resolve("vendor")).equals("0x8086", ignoreCase = true)) {
                            return@mapNotNull null
                        }
                        val index = card.fileName.toString().removePrefix("card").toIntOrNull()
                            ?: return@mapNotNull null
                        val name = readSysfs(device.resolve("product_name"))
                            ?.takeIf { it.isNotBlank() }
                            ?: "Intel GPU " + index
                        GpuStats(
                            id = "intel-card" + index,
                            index = index,
                            name = name,
                            utilizationPercent = readIntelGpuUtilization(card.fileName.toString()),
                            memoryUsedMiB = readSysfs(device.resolve("mem_info_vram_used"))
                                ?.toLongOrNull()?.div(1024 * 1024) ?: -1,
                            memoryTotalMiB = readSysfs(device.resolve("mem_info_vram_total"))
                                ?.toLongOrNull()?.div(1024 * 1024) ?: -1,
                        )
                    }
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseIntelGpuUtilization(output: String): Int? =
        Regex("\"busy\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)")
            .findAll(output)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .maxOrNull()
            ?.toInt()
            ?.coerceIn(0, 100)

    private fun readIntelGpuUtilization(cardName: String): Int {
        return try {
            val process = ProcessBuilder(
                "intel_gpu_top",
                "-J",
                "-s", "250",
                "-n", "2",
                "-d", "drm:/dev/dri/" + cardName,
                "-o", "-",
            ).redirectErrorStream(true).start()
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return -1
            }
            if (process.exitValue() != 0) return -1
            parseIntelGpuUtilization(process.inputStream.bufferedReader().use { it.readText() }) ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun nvidiaGpus(): List<GpuStats> {
        return try {
            val process = ProcessBuilder(
                "nvidia-smi",
                "--query-gpu=index,name,utilization.gpu,memory.used,memory.total",
                "--format=csv,noheader,nounits",
            ).redirectErrorStream(true).start()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return emptyList()
            }
            if (process.exitValue() != 0) return emptyList()
            process.inputStream.bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val fields = line.split(",", limit = 5).map(String::trim)
                    if (fields.size != 5) return@mapNotNull null
                    val index = fields[0].toIntOrNull() ?: return@mapNotNull null
                    GpuStats(
                        id = "nvidia-" + index,
                        index = index,
                        name = fields[1],
                        utilizationPercent = fields[2].toIntOrNull()?.coerceIn(0, 100) ?: -1,
                        memoryUsedMiB = fields[3].toLongOrNull() ?: -1,
                        memoryTotalMiB = fields[4].toLongOrNull() ?: -1,
                    )
                }.toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readSysfs(path: Path): String? =
        try {
            if (Files.isRegularFile(path)) Files.readString(path).trim() else null
        } catch (_: Exception) {
            null
        }

    private fun physicalRam(): Int {
        val total = os?.totalMemorySize ?: return -1
        val free = os.freeMemorySize
        return if (total > 0) (100 - free * 100 / total).toInt().coerceIn(0, 100) else -1
    }
}
