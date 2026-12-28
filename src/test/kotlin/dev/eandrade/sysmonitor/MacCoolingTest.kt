package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class MacCoolingTest {
    @Test
    fun parsesSmcTemperaturesAndIgnoresInvalidReadings() {
        assertEquals(
            MacSensors(Cooling(61.8), Cooling(52.5)),
            parseMacSensors("CPU: 61.8 °C\nGPU: 52,5 °C"),
        )
        assertEquals(MacSensors(), parseMacSensors("Error: no SMC found\nCPU: 0.0 °C\nGPU: 999 °C"))
        assertEquals(MacSensors(), parseMacSensors("Battery temp: 31°C\nCPU: 100°F"))
    }

    @Test
    fun includesCpuOnceAndPreservesStoppedFansWithoutGpuChannels() {
        val readings = parseMacSensors(
            "CPU temp: \u001b[32m47.2°C\u001b[0m\nFan 0 speed: 0 RPM\nFan 1 speed: 2345 RPM\nFan1: 2345 RPM\nGPU fan: 400 RPM\nCPU fan: 1800 RPM\nCPU Fan: 1800 RPM\nCPU: 0.0 °C",
        )
        assertEquals(Cooling(47.2, 1800), readings.cpu)
        assertEquals(mapOf("FAN 0" to 0, "FAN 1" to 2345, "CPU FAN" to 1800), readings.fans)
    }
}
