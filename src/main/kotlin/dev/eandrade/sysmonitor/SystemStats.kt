package dev.eandrade.sysmonitor

import com.sun.management.OperatingSystemMXBean
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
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
    val cooling: Cooling = Cooling(),
)

data class NetworkStats(val receivedBytesPerSecond: Long, val transmittedBytesPerSecond: Long)

data class ClaudeUsageWindow(val usedPercent: Int, val resetsAt: Long?) {
    val remainingPercent: Int get() = 100 - usedPercent
}

data class ClaudeUsage(val fiveHour: ClaudeUsageWindow?, val sevenDay: ClaudeUsageWindow?) {
    val gaugeUsagePercent: Int? get() = fiveHour?.usedPercent ?: sevenDay?.usedPercent
}

data class CodexUsageWindow(val usedPercent: Int, val resetsAt: Long?, val windowDurationMinutes: Long?) {
    val remainingPercent: Int get() = 100 - usedPercent
}

data class CodexUsage(val primary: CodexUsageWindow?, val secondary: CodexUsageWindow?) {
    val dailyWindow: CodexUsageWindow?
        get() = listOfNotNull(primary, secondary)
            .filter { it.windowDurationMinutes != null && it.windowDurationMinutes in 1..1440 }
            .minByOrNull { it.windowDurationMinutes!! }
    val weeklyWindow: CodexUsageWindow?
        get() = listOfNotNull(primary, secondary).firstOrNull { it.windowDurationMinutes == 10080L }
    val gaugeUsagePercent: Int? get() = dailyWindow?.usedPercent ?: weeklyWindow?.usedPercent
}

data class AntigravityUsageBucket(
    val id: String,
    val remainingPercent: Int?,
    val remainingAmount: Double?,
    val resetsAt: Long?,
)

data class AntigravityUsage(val buckets: List<AntigravityUsageBucket>, val updatedAt: Long? = null) {
    val dailyBuckets: List<AntigravityUsageBucket>
        get() = buckets.filter { it.id.isDailyQuotaBucket() }
    val weeklyBuckets: List<AntigravityUsageBucket>
        get() = buckets.filter { it.id.isWeeklyQuotaBucket() }
    val gaugeUsagePercent: Int?
        get() = dailyBuckets.ifEmpty { weeklyBuckets }
            .mapNotNull { it.remainingPercent?.let { remaining -> 100 - remaining } }
            .maxOrNull()
}

data class OllamaStatus(
    val installed: Boolean,
    val serviceAvailable: Boolean,
    val models: List<String>,
    val details: Map<String, OllamaModelDetails> = emptyMap(),
)

internal enum class UsageIndicator { CLAUDE, CODEX, ANTIGRAVITY, OLLAMA }
internal data class UsageIndicatorBounds(val indicator: UsageIndicator, val start: Int, val endExclusive: Int)

internal fun usageIndicatorAt(x: Int, bounds: List<UsageIndicatorBounds>): UsageIndicator? =
    bounds.firstOrNull { x in it.start until it.endExclusive }?.indicator

internal fun availableUsageIndicators(
    claudeInstalled: Boolean,
    codexInstalled: Boolean,
    antigravityInstalled: Boolean,
    ollamaInstalled: Boolean,
): List<UsageIndicator> = buildList {
    if (claudeInstalled) add(UsageIndicator.CLAUDE)
    if (codexInstalled) add(UsageIndicator.CODEX)
    if (antigravityInstalled) add(UsageIndicator.ANTIGRAVITY)
    if (ollamaInstalled) add(UsageIndicator.OLLAMA)
}

private fun String.isWeeklyQuotaBucket(): Boolean {
    val normalized = lowercase()
    return normalized.contains("week") || normalized.contains("7-day") || normalized.contains("7 day") || normalized.contains("7d")
}

private fun String.isDailyQuotaBucket(): Boolean {
    val normalized = lowercase()
    return !isWeeklyQuotaBucket() && (normalized.contains("daily") || normalized.contains("day") || normalized.contains("24h") ||
        normalized.contains("24-hour") || normalized.contains("24 hour") || normalized.contains("1-day") || normalized.contains("1 day")
        )
}

data class MonitorSnapshot(
    val cpuPercent: Int,
    val ramPercent: Int,
    val network: NetworkStats,
    val gpus: List<GpuStats>,
    val claudeUsage: ClaudeUsage? = null,
    val codexUsage: CodexUsage? = null,
    val antigravityUsage: AntigravityUsage? = null,
    val ollamaStatus: OllamaStatus? = null,
    val claudeInstalled: Boolean = false,
    val codexInstalled: Boolean = false,
    val antigravityInstalled: Boolean = false,
    val cpuCooling: Cooling = Cooling(),
    val boardFans: Map<String, Int> = emptyMap(),
    val machine: MachineInfo? = null,
)

/** System metrics facade. Unsupported or unavailable readings are reported as -1. */
object SystemStats {
    private val os = ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean
    private val machine by lazy { runCatching { readMachineInfo() }.getOrNull() }
    private val platformMetrics = platformMetricsProvider(
        System.getProperty("os.name"),
        LinuxMetricsProvider(::linuxRam, ::linuxNetwork, ::linuxGpus),
        PortableMetricsProvider(::physicalRam),
        NativeMetricsProvider(::physicalRam, ::windowsNetwork, ::nvidiaGpus, ::windowsBoardFans, ::windowsCpuCooling),
        NativeMetricsProvider(::physicalRam, ::macosNetwork, ::macGpus, ::macBoardFans, ::macCpuCooling),
    )
    private var previousNetworkCounters = emptyMap<String, NetworkCounters>()
    private var previousNetworkAtNanos = 0L

    internal data class NetworkCounters(val received: Long, val transmitted: Long)
    private val nativeNetworkCounters = ConcurrentHashMap<String, Map<String, NetworkCounters>>()
    private val nativeNetworkAt = ConcurrentHashMap<String, Long>()

    private fun windowsNetwork(): NetworkStats {
        val output = runCommand(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            "Get-NetAdapterStatistics | Select-Object Name,ReceivedBytes,SentBytes | ConvertTo-Json -Compress",
        ) ?: return NetworkStats(-1, -1)
        val counters = parseWindowsNetworkCounters(output)
        return networkRate("windows", counters)
    }

    private fun macGpus(): List<GpuStats> {
        val nvidia = nvidiaGpus()
        if (nvidia.isNotEmpty()) return nvidia
        val sensor = macGpuCooling()
        if (sensor.temperatureC == null) return emptyList()
        return listOf(GpuStats("mac-smc", 0, "GPU · SMC", -1, -1, -1, sensor))
    }

    private fun macosNetwork(): NetworkStats {
        val output = runCommand("/usr/sbin/netstat", "-ibn") ?: return NetworkStats(-1, -1)
        return networkRate("macos", parseMacosNetworkCounters(output))
    }

    internal fun parseWindowsNetworkCounters(json: String): Map<String, NetworkCounters> = runCatching {
        val root = JsonParser.parseString(json)
        val rows = if (root.isJsonArray) root.asJsonArray else listOf(root)
        rows.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val row = element.asJsonObject
            val name = row.get("Name")?.asString ?: return@mapNotNull null
            val received = row.get("ReceivedBytes")?.asLong ?: return@mapNotNull null
            val sent = row.get("SentBytes")?.asLong ?: return@mapNotNull null
            name to NetworkCounters(received, sent)
        }.toMap()
    }.getOrDefault(emptyMap())

    internal fun parseMacosNetworkCounters(output: String): Map<String, NetworkCounters> {
        val lines = output.lineSequence().filter(String::isNotBlank).toList()
        val header = lines.firstOrNull()?.trim()?.split(Regex("\\s+")) ?: return emptyMap()
        val nameIndex = header.indexOf("Name")
        val inputIndex = header.indexOf("Ibytes")
        val outputIndex = header.indexOf("Obytes")
        if (nameIndex < 0 || inputIndex < 0 || outputIndex < 0) return emptyMap()
        return lines.drop(1).mapNotNull { line ->
            val fields = line.trim().split(Regex("\\s+"))
            val name = fields.getOrNull(nameIndex)?.takeIf { it != "lo0" } ?: return@mapNotNull null
            val received = fields.getOrNull(inputIndex)?.toLongOrNull() ?: return@mapNotNull null
            val sent = fields.getOrNull(outputIndex)?.toLongOrNull() ?: return@mapNotNull null
            name to NetworkCounters(received, sent)
        }.toMap()
    }

    @Synchronized
    private fun networkRate(key: String, current: Map<String, NetworkCounters>): NetworkStats {
        if (current.isEmpty()) return NetworkStats(-1, -1)
        val now = System.nanoTime()
        val previousAt = nativeNetworkAt.put(key, now)
        val previous = nativeNetworkCounters.put(key, current)
        if (previousAt == null || previous == null) return NetworkStats(0, 0)
        val elapsed = (now - previousAt) / 1_000_000_000.0
        if (elapsed <= 0) return NetworkStats(0, 0)
        val received = current.mapNotNull { (name, count) -> previous[name]?.let { (count.received - it.received).coerceAtLeast(0) } }.sum()
        val sent = current.mapNotNull { (name, count) -> previous[name]?.let { (count.transmitted - it.transmitted).coerceAtLeast(0) } }.sum()
        return NetworkStats((received / elapsed).toLong(), (sent / elapsed).toLong())
    }

    private fun runCommand(vararg command: String): String? = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            null
        } else if (process.exitValue() == 0) process.inputStream.bufferedReader().use { it.readText() } else null
    } catch (_: Exception) {
        null
    }

    fun snapshot(): MonitorSnapshot {
        val claude = claudeUsage()
        val codex = CodexUsageReader.current()
        val antigravity = AntigravityUsageReader.current()
        return MonitorSnapshot(
            cpu(), ram(), platformMetrics.network(), platformMetrics.gpus(), claude,
            codex, antigravity, OllamaStatusReader.current(),
            claudeInstalled = claude != null || isExecutableAvailable("claude") ||
                Files.isExecutable(Paths.get(System.getProperty("user.home"), ".local", "bin", "claude")) ||
                isNvmExecutableAvailable("claude") ||
                Files.isRegularFile(Paths.get(System.getProperty("user.home"), ".claude", "settings.json")),
            codexInstalled = CodexUsageReader.isInstalled(),
            antigravityInstalled = AntigravityUsageReader.isInstalled(),
            cpuCooling = platformMetrics.processorSensors(),
            boardFans = platformMetrics.motherboardFans(),
            machine = machine,
        )
    }

    private fun isExecutableAvailable(name: String): Boolean = System.getenv("PATH").orEmpty()
        .split(System.getProperty("path.separator"))
        .filter(String::isNotBlank)
        .any { directory -> runCatching { Files.isExecutable(Paths.get(directory).resolve(name)) }.getOrDefault(false) }

    private fun isNvmExecutableAvailable(name: String): Boolean = runCatching {
        val root = Paths.get(System.getProperty("user.home"), ".nvm", "versions", "node")
        if (!Files.isDirectory(root)) return@runCatching false
        Files.list(root).use { versions -> versions.anyMatch { Files.isExecutable(it.resolve("bin").resolve(name)) } }
    }.getOrDefault(false)

    internal fun parseCodexUsage(json: String): CodexUsage? = runCatching {
        val response = JsonParser.parseString(json).asJsonObject
        val result = response.getAsJsonObject("result") ?: response
        fun JsonObject.objectOrNull(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
        val byLimit = result.objectOrNull("rateLimitsByLimitId")
        val limits = byLimit?.objectOrNull("codex")
            ?: byLimit?.entrySet()?.firstOrNull()?.value?.takeIf { it.isJsonObject }?.asJsonObject
            ?: result.objectOrNull("rateLimits")
            ?: return null

        fun window(name: String): CodexUsageWindow? {
            val value = limits.objectOrNull(name) ?: return null
            val used = value.get("usedPercent")?.asInt?.coerceIn(0, 100) ?: return null
            val reset = value.get("resetsAt")?.takeUnless { it.isJsonNull }?.asLong
            val duration = value.get("windowDurationMins")?.takeUnless { it.isJsonNull }?.asLong
            return CodexUsageWindow(used, reset, duration)
        }

        CodexUsage(window("primary"), window("secondary"))
            .takeIf { it.primary != null || it.secondary != null }
    }.getOrNull()

    internal fun parseAntigravityUsage(json: String): AntigravityUsage? = runCatching {
        val response = JsonParser.parseString(json).asJsonObject
        val quota = response.get("quota")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val buckets = quota.entrySet().mapNotNull { (id, element) ->
            if (!element.isJsonObject) return@mapNotNull null
            val values = element.asJsonObject
            if (values.get("disabled")?.takeUnless { it.isJsonNull }?.asBoolean == true) return@mapNotNull null
            val fraction = values.get("remaining_fraction")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asDouble?.coerceIn(0.0, 1.0)
            val amount = values.get("remaining_amount")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asDouble?.coerceAtLeast(0.0)
            if (fraction == null && amount == null) return@mapNotNull null
            val reset = values.get("reset_time")?.takeUnless { it.isJsonNull }?.let { value ->
                if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) value.asLong
                else runCatching { Instant.parse(value.asString).epochSecond }.getOrNull()
            }
            AntigravityUsageBucket(id, fraction?.let { (it * 100).toInt() }, amount, reset)
        }
        val updatedAt = response.get("updated_at")?.takeUnless { it.isJsonNull }?.asLong
        AntigravityUsage(buckets, updatedAt).takeIf { it.buckets.isNotEmpty() }
    }.getOrNull()

    internal fun parseAntigravityUsageReport(report: String): AntigravityUsage? {
        val buckets = report.lineSequence().mapNotNull { line ->
            val fields = line.split('\t').map(String::trim)
            if (fields.size < 3 || fields.first().isBlank()) return@mapNotNull null
            val remaining = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*%")
                .find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt()?.coerceIn(0, 100)
                ?: return@mapNotNull null
            val reset = fields.firstNotNullOfOrNull { field ->
                runCatching { Instant.parse(field).epochSecond }.getOrNull()
            }
            val period = fields.drop(1).firstOrNull {
                it.contains("limit", ignoreCase = true) || it.contains("quota", ignoreCase = true)
            } ?: "quota"
            AntigravityUsageBucket("${fields.first()} · $period", remaining, null, reset)
        }.toList()
        return AntigravityUsage(buckets, Instant.now().epochSecond).takeIf { it.buckets.isNotEmpty() }
    }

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

    internal fun antigravityUsageFromCache(): AntigravityUsage? {
        val path = Paths.get(System.getProperty("user.home"), ".cache", "system-monitor", "antigravity-usage.json")
        return try {
            if (!Files.isRegularFile(path)) null else parseAntigravityUsage(Files.readString(path))
        } catch (_: Exception) {
            null
        }
    }

    fun cpu(): Int = os?.cpuLoad?.takeIf { it >= 0 }?.let { (it * 100).toInt().coerceIn(0, 100) } ?: -1

    fun ram(): Int = platformMetrics.ramPercent()

    private fun linuxRam(): Int {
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
    private fun linuxNetwork(): NetworkStats {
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

    private fun linuxGpus(): List<GpuStats> = amdGpus() + intelGpus() + nvidiaGpus()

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
                            cooling = gpuCooling(device),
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
                            cooling = gpuCooling(device),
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

    internal fun parseOllamaModels(output: String): List<String> = output.lineSequence()
        .drop(1)
        .mapNotNull { line -> line.trim().takeIf(String::isNotEmpty)?.split(Regex("\\s+"))?.firstOrNull() }
        .toList()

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

    internal fun nvidiaGpus(): List<GpuStats> = runCommand(
        "nvidia-smi",
        "--query-gpu=index,utilization.gpu,memory.used,memory.total,temperature.gpu,fan.speed,name",
        "--format=csv,noheader,nounits",
    )?.let(::parseNvidiaGpus).orEmpty()

    internal fun parseNvidiaGpus(output: String): List<GpuStats> = output.lineSequence().mapNotNull { line ->
        // Keep the name last so embedded commas do not shift sensor readings.
        val fields = line.split(',', limit = 7).map(String::trim)
        if (fields.size != 7) return@mapNotNull null
        val index = fields[0].toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
        GpuStats(
            id = "nvidia-$index",
            index = index,
            name = fields[6].removeSurrounding("\"").ifBlank { "NVIDIA GPU $index" },
            utilizationPercent = fields[1].toIntOrNull()?.takeIf { it in 0..100 } ?: -1,
            memoryUsedMiB = fields[2].toLongOrNull()?.takeIf { it >= 0 } ?: -1,
            memoryTotalMiB = fields[3].toLongOrNull()?.takeIf { it > 0 } ?: -1,
            cooling = Cooling(
                temperatureC = fields[4].toDoubleOrNull()?.takeIf { it in -40.0..150.0 },
                fanPercent = fields[5].toIntOrNull()?.takeIf { it >= 0 },
            ),
        )
    }.toList()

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
