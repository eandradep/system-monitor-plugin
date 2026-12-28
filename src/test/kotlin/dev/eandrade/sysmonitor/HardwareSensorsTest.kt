package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class HardwareSensorsTest {
    @get:Rule val folder = TemporaryFolder()
    private val root: Path get() = folder.root.toPath()

    private fun device(path: String, driver: String, vararg values: Pair<String, String>) {
        val dir = Files.createDirectories(root.resolve(path))
        Files.writeString(dir.resolve("name"), driver)
        values.forEach { (key, value) -> Files.writeString(dir.resolve(key), "$value\n") }
    }

    @Test
    fun usesCpuSensorAndSeparatesUnidentifiedBoardFans() {
        device("hwmon0", "k10temp", "temp1_label" to "Tctl", "temp1_input" to "51125",
            "temp3_label" to "Tccd1", "temp3_input" to "62000")
        device("hwmon1", "nct6799", "temp1_input" to "85000", "fan1_input" to "854",
            "fan2_input" to "2657", "fan3_input" to "0")
        device("hwmon2", "amdgpu", "fan1_input" to "1500")
        assertEquals(Cooling(51.125), cpuCooling(root))
        assertEquals(mapOf("FAN1" to 854, "FAN2" to 2657), boardFans(root))
    }

    @Test
    fun prefersPackageTemperatureAndRecognizesCpuFanOnMotherboard() {
        device("hwmon0", "coretemp", "temp2_label" to "Package id 0", "temp2_input" to "44000",
            "temp1_label" to "Core 0", "temp1_input" to "47000")
        device("hwmon1", "it87", "fan2_label" to "CPU_FAN", "fan2_input" to "1234")
        assertEquals(Cooling(44.0, 1234), cpuCooling(root))
        assertEquals(mapOf("CPU_FAN" to 1234), boardFans(root))
    }

    @Test
    fun readsArmCpuThermalZoneWhenHwmonOnlyExposesFans() {
        device("thermal/thermal_zone0", "thermal", "type" to "cpu-thermal", "temp" to "41250")
        device("thermal/thermal_zone1", "thermal", "type" to "gpu-thermal", "temp" to "63000")
        device("hwmon/hwmon0", "pwmfan", "fan1_input" to "1120")
        assertEquals(Cooling(41.25), cpuCooling(root.resolve("hwmon")))
        assertEquals(mapOf("FAN1" to 1120), boardFans(root.resolve("hwmon")))
    }

    @Test
    fun includesStoppedCpuFanOnceAndExcludesLaptopGpuFan() {
        device("hwmon0", "asus", "fan1_label" to "CPU Fan", "fan1_input" to "0",
            "fan2_label" to "GPU Fan", "fan2_input" to "2500")
        device("hwmon1", "asus_wmi", "fan1_label" to "CPU FAN", "fan1_input" to "0")
        device("hwmon2", "thinkpad", "fan1_input" to "2300")
        assertEquals(Cooling(rpm = 0), cpuCooling(root))
        assertEquals(mapOf("CPU Fan" to 0, "FAN1" to 2300), boardFans(root))
    }

    @Test
    fun readsOnlyTheRequestedGpuAndDistinguishesStoppedFromMissing() {
        device("card0/hwmon/hwmon2", "amdgpu", "temp1_input" to "42500", "temp1_label" to "edge",
            "temp2_input" to "60000", "temp2_label" to "junction", "fan1_input" to "0")
        device("card1/hwmon/hwmon3", "i915", "temp1_input" to "38000")
        assertEquals(Cooling(42.5, 0), gpuCooling(root.resolve("card0")))
        assertEquals(Cooling(38.0), gpuCooling(root.resolve("card1")))
        assertEquals(Cooling(), gpuCooling(root.resolve("card2")))
    }

    @Test
    fun ignoresUnavailableAndMalformedReadings() {
        assertEquals(Cooling(), cpuCooling(root.resolve("missing")))
        device("hwmon0", "coretemp", "temp1_input" to "error", "temp2_input" to "999999")
        device("hwmon1", "it87", "fan1_input" to "-1", "fan1_label" to "CPU Fan")
        assertEquals(Cooling(), cpuCooling(root))
        assertEquals(emptyMap<String, Int>(), boardFans(root))
    }
}
