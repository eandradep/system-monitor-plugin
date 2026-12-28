package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowsCoolingTest {
    @Test
    fun prefersProcessorPackageAndExplicitFanOverOtherSensors() {
        val readings = """[
            {"SensorType":"Temperature","Identifier":"/intelcpu/0/temperature/0","Name":"CPU Core #1","Value":74},
            {"SensorType":"Temperature","Identifier":"/intelcpu/0/temperature/1","Name":"CPU Package","Value":64.5},
            {"SensorType":"Temperature","Identifier":"/gpu-nvidia/0/temperature/0","Name":"GPU","Value":88},
            {"SensorType":"Fan","Name":"CPU_FAN","Value":1462},
            {"SensorType":"Fan","Name":"Fan #1","Value":1988}
        ]"""
        assertEquals(Cooling(64.5, 1462), parseWindowsSensors(readings).cpu)
    }

    @Test
    fun fallsBackToHottestCoreAndPreservesStoppedFan() {
        val readings = """[
            {"SensorType":"Temperature","Identifier":"/amdcpu/0/temperature/0","Name":"Core #1","Value":44},
            {"SensorType":"Temperature","Identifier":"/amdcpu/0/temperature/1","Name":"Core #2","Value":49},
            {"SensorType":"Fan","Name":"CPU Fan","Value":0}
        ]"""
        assertEquals(Cooling(49.0, 0), parseWindowsSensors(readings).cpu)
    }

    @Test
    fun unavailableProviderAndInvalidReadingsReturnEmptyCooling() {
        assertEquals(WindowsSensors(), parseWindowsSensors("No provider"))
        assertEquals(WindowsSensors(), parseWindowsSensors("""[
            {"SensorType":"Temperature","Identifier":"/amdcpu/0/temperature/0","Value":0},
            {"SensorType":"Temperature","Identifier":"/intelcpu/0/temperature/0","Value":null},
            {"SensorType":"Fan","Name":"CPU Fan","Value":-1}
        ]"""))
    }

    @Test
    fun groupsBoardChannelsWithoutMixingGpuOrPowerSupplyFans() {
        val sensors = parseWindowsSensors("""[
            {"SensorType":"Fan","Identifier":"/lpc/nct6799/0/fan/1","Name":"CPU Fan","Value":1350.5},
            {"SensorType":"Fan","Identifier":"/lpc/nct6799/0/fan/2","Name":"System","Value":980},
            {"SensorType":"Fan","Identifier":"/lpc/nct6799/0/fan/2","Name":"System","Value":980},
            {"SensorType":"Fan","Identifier":"/mainboard/0/fan/0","Name":"System","Value":0},
            {"SensorType":"Fan","Identifier":"/gpu-nvidia/0/fan/1","Name":"CPU Fan","Value":4567},
            {"SensorType":"Fan","Identifier":"/psu/0/fan/0","Name":"Fan","Value":795},
            {"SensorType":"Fan","Identifier":"/lpc/nct6799/0/fan/3","Name":"Chassis","Value":null}
        ]""")
        assertEquals(1351, sensors.cpu.rpm)
        assertEquals(mapOf("CPU Fan" to 1351, "System" to 980, "System (2)" to 0), sensors.fans)
    }
}
