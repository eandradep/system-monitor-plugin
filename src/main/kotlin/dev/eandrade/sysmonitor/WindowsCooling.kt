package dev.eandrade.sysmonitor

import com.google.gson.JsonParser
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal data class WindowsSensors(val cpu: Cooling = Cooling(), val fans: Map<String, Int> = emptyMap())

internal fun windowsCpuCooling(): Cooling = WindowsCooling.current().cpu
internal fun windowsBoardFans(): Map<String, Int> = WindowsCooling.current().fans

private object WindowsCooling {
    private val query = """
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
        foreach (${'$'}ns in 'root\LibreHardwareMonitor','root\OpenHardwareMonitor') {
            ${'$'}rows = @(Get-CimInstance -Namespace ${'$'}ns -ClassName Sensor -ErrorAction SilentlyContinue |
                Where-Object { ${'$'}_.SensorType -in 'Temperature','Fan' } |
                Select-Object SensorType,Identifier,Name,Value)
            if (${'$'}rows.Count) { ConvertTo-Json -InputObject ${'$'}rows -Compress; break }
        }
    """.trimIndent()

    @Volatile private var cached = WindowsSensors()
    @Volatile private var refreshing = false
    private var lastCheck: Long? = null

    @Synchronized
    fun current(): WindowsSensors {
        val now = System.nanoTime()
        val interval = if (cached == WindowsSensors()) 60L else 5L
        if (refreshing || lastCheck?.let { now - it < TimeUnit.SECONDS.toNanos(interval) } == true) return cached
        lastCheck = now
        refreshing = true
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                cached = runCatching { readSensors() }.getOrDefault(WindowsSensors())
            } finally {
                refreshing = false
            }
        }
        return cached
    }

    private fun readSensors(): WindowsSensors {
        val process = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", query)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val timeout = AppExecutorUtil.getAppScheduledExecutorService()
            .schedule({ process.destroyForcibly() }, 4, TimeUnit.SECONDS)
        try {
            val json = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return if (process.waitFor() == 0) parseWindowsSensors(json) else WindowsSensors()
        } finally {
            timeout.cancel(false)
            if (process.isAlive) process.destroyForcibly()
        }
    }
}

private val processorPath = Regex("^/(intelcpu|amdcpu|cpu)/", RegexOption.IGNORE_CASE)
private val processorFan = Regex("cpu[ _-]*[0-9]*[ _-]*(fan|opt)?[ _-]*[0-9]*", RegexOption.IGNORE_CASE)

private val boardPath = Regex("^/(lpc|mainboard|motherboard|embeddedcontroller|superio)/", RegexOption.IGNORE_CASE)

internal fun parseWindowsSensors(json: String): WindowsSensors {
    val rows = runCatching { JsonParser.parseString(json).asJsonArray }.getOrNull() ?: return WindowsSensors()
    var packageTemp: Double? = null
    var coreTemp: Double? = null
    var rpm: Int? = null
    val fans = linkedMapOf<String, Int>()
    val channels = mutableSetOf<String>()
    for (row in rows) {
        if (!row.isJsonObject) continue
        fun field(key: String) = row.asJsonObject[key]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val value = field("Value").toDoubleOrNull() ?: continue
        val name = field("Name").trim()
        when (field("SensorType")) {
            "Fan" -> {
                if (value !in 0.0..100000.0) continue
                val id = field("Identifier").lowercase()
                val cpu = processorFan.matches(name)
                if (!boardPath.containsMatchIn(id) && !processorPath.containsMatchIn(id) && !(id.isEmpty() && cpu)) continue
                if (id.isNotEmpty() && !channels.add(id)) continue
                val speed = value.roundToInt()
                if (cpu && rpm == null) rpm = speed
                val label = name.ifBlank { "FAN${fans.size + 1}" }
                var key = label
                var suffix = 2
                while (key in fans) key = "$label (${suffix++})"
                fans[key] = speed
            }
            "Temperature" -> {
                if (!processorPath.containsMatchIn(field("Identifier")) || value !in 0.1..150.0) continue
                if (listOf("Package", "Tdie", "Tctl").any { name.contains(it, ignoreCase = true) }) {
                    packageTemp = maxOf(packageTemp ?: value, value)
                } else if (!name.contains("distance", ignoreCase = true)) {
                    coreTemp = maxOf(coreTemp ?: value, value)
                }
            }
        }
    }
    return WindowsSensors(Cooling(packageTemp ?: coreTemp, rpm), fans)
}
