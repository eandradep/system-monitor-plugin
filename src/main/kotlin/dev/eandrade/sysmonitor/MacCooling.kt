package dev.eandrade.sysmonitor

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal data class MacSensors(
    val cpu: Cooling = Cooling(),
    val gpu: Cooling = Cooling(),
    val fans: Map<String, Int> = emptyMap(),
)

private val macTemperature = Regex("""(?im)^\s*(CPU|GPU)(?:\s+temp(?:erature)?)?\s*:\s*(\d+(?:[.,]\d+)?)\s*°?C\b""")
private val macFan = Regex("""(?im)^\s*(Fan\s*\d+|CPU fan)(?:\s+speed)?\s*:\s*(\d+)\s*RPM\b""")

internal fun parseMacSensors(output: String): MacSensors {
    val clean = output.replace(Regex("""\x1B\[[0-9;]*m"""), "")
    val temperatures = macTemperature.findAll(clean).mapNotNull { match ->
        val value = match.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
        // The SMC tool returns 0 for an unreadable sensor.
        if (value <= 0 || value > 150) return@mapNotNull null
        match.groupValues[1].uppercase() to value
    }.toMap()
    val fans = macFan.findAll(clean).mapNotNull { match ->
        val rpm = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
        val label = match.groupValues[1].uppercase().replace(Regex("""^FAN\s*"""), "FAN ")
        label to rpm
    }.toMap()
    return MacSensors(Cooling(temperatures["CPU"], fans["CPU FAN"]), Cooling(temperatures["GPU"]), fans)
}

private fun macSensorCommand(name: String, vararg args: String): String {
    val paths = listOf("/opt/homebrew/bin", "/usr/local/bin") + System.getenv("PATH").orEmpty().split(':')
    val executable = paths.filter { it.startsWith('/') }.map { Path.of(it, name) }
        .firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) } ?: return ""
    return try {
        val process = ProcessBuilder(executable.toString(), *args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            if (process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0) {
                process.inputStream.bufferedReader().use { it.readText() }
            } else ""
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        ""
    } catch (_: java.io.IOException) {
        ""
    }
}

private var cachedMacSensors = MacSensors()
private var lastMacRead: Long? = null

@Synchronized
private fun macSensors(): MacSensors {
    val now = System.nanoTime()
    if (lastMacRead?.let { now - it < TimeUnit.SECONDS.toNanos(5) } == true) return cachedMacSensors
    val temperatures = macSensorCommand("osx-cpu-temp", "-c", "-g")
    // iStats exposes absolute RPM. osx-cpu-temp -f can report speed above the minimum instead.
    val stats = macSensorCommand("istats", "all", "--no-graphs")
    cachedMacSensors = parseMacSensors("$stats\n$temperatures")
    lastMacRead = now
    return cachedMacSensors
}

internal fun macCpuCooling(): Cooling = macSensors().cpu
internal fun macGpuCooling(): Cooling = macSensors().gpu
internal fun macBoardFans(): Map<String, Int> = macSensors().fans
