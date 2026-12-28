package dev.eandrade.sysmonitor

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class Cooling(val temperatureC: Double? = null, val rpm: Int? = null, val fanPercent: Int? = null)

private val cpuDrivers = setOf(
    "k10temp", "zenpower", "coretemp", "cpu_thermal", "cpu-thermal", "cpu_thermal_zone",
    "cpu_thermal0", "cpu_thermal1", "x86_pkg_temp", "cpu0_thermal", "cpu1_thermal",
)
private val gpuDrivers = setOf("amdgpu", "radeon", "nouveau", "i915", "xe", "nvidia")
private val gpuFanLabel = Regex("""(?:gpu|graphics|video|vga)""", RegexOption.IGNORE_CASE)
private val cpuFanLabel = Regex("""cpu[ _-]*\d*[ _-]*(fan|opt)?[ _-]*\d*""", RegexOption.IGNORE_CASE)

private fun Path.entries(pattern: String): List<Path> = runCatching {
    Files.newDirectoryStream(this, pattern).use { it.sorted() }
}.getOrDefault(emptyList())

private fun Path.readSensor(name: String): String? = runCatching {
    Files.newBufferedReader(resolve(name)).use { it.readLine()?.trim() }
}.getOrNull()

private fun Path.temperature(): Double? {
    val readings = entries("temp[0-9]*_input").mapNotNull { input ->
        val key = input.fileName.toString().removeSuffix("_input")
        val value = readSensor("${key}_input")?.toIntOrNull()?.takeIf { it in -50000..150000 } ?: return@mapNotNull null
        val priority = when (val label = readSensor("${key}_label")?.lowercase()) {
            "tdie", "edge", "gpu" -> 0
            "tctl" -> 1
            else -> when {
                label?.startsWith("package id") == true -> 0
                label.isNullOrEmpty() && key == "temp1" -> 2
                else -> 3
            }
        }
        priority to value
    }
    val best = readings.minOfOrNull { it.first } ?: return null
    return readings.filter { it.first == best }.maxOf { it.second } / 1000.0
}

private data class Fan(val name: String, val rpm: Int, val cpu: Boolean)

private fun Path.fans(): List<Fan> = entries("fan[0-9]*_input").mapNotNull { input ->
    val key = input.fileName.toString().removeSuffix("_input")
    val rpm = readSensor("${key}_input")?.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
    val label = readSensor("${key}_label")?.takeIf { it.isNotBlank() } ?: key.uppercase()
    Fan(label, rpm, cpuFanLabel.matches(label))
}

private fun Path.cpuZoneTemperature(): Double? = entries("thermal_zone*").mapNotNull { zone ->
    if (zone.readSensor("type")?.lowercase() !in cpuDrivers) return@mapNotNull null
    zone.readSensor("temp")?.toIntOrNull()?.takeIf { it in -50000..150000 }?.div(1000.0)
}.maxOrNull()

internal fun cpuCooling(root: Path = Paths.get("/sys/class/hwmon")): Cooling {
    val devices = root.entries("hwmon*")
    val temperature = devices.filter { it.readSensor("name")?.lowercase() in cpuDrivers }
        .mapNotNull { it.temperature() }.maxOrNull() ?: root.resolveSibling("thermal").cpuZoneTemperature()
    val rpm = devices.firstNotNullOfOrNull { device -> device.fans().firstOrNull { it.cpu }?.rpm }
    return Cooling(temperature, rpm)
}

internal fun gpuCooling(device: Path): Cooling {
    val devices = device.resolve("hwmon").entries("hwmon*")
    return Cooling(
        devices.firstNotNullOfOrNull { it.temperature() },
        devices.firstNotNullOfOrNull { it.fans().firstOrNull()?.rpm },
    )
}

internal fun boardFans(root: Path = Paths.get("/sys/class/hwmon")): Map<String, Int> = buildMap {
    for (device in root.entries("hwmon*")) {
        val driver = device.readSensor("name")?.lowercase() ?: continue
        if (driver in gpuDrivers || driver.contains("gpu")) continue
        for (fan in device.fans()) {
            if (gpuFanLabel.containsMatchIn(fan.name) || (fan.rpm == 0 && !fan.cpu)) continue
            if (fan.cpu && entries.any { it.key.equals(fan.name, ignoreCase = true) && it.value == fan.rpm }) continue
            val key = if (fan.name in this) "${device.fileName} ${fan.name}" else fan.name
            put(key, fan.rpm)
        }
    }
}
