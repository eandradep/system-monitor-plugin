package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class MachineSummaryTest {
    private val snapshot = MonitorSnapshot(0, 0, NetworkStats(0, 0), emptyList())

    @Test
    fun preservesGpuOrderAndFormatsFractionalMemory() {
        val integrated = GpuStats("intel", 0, "Intel UHD", 0, -1, -1)
        val discrete = GpuStats("nvidia", 1, "RTX 2060", 50, 1024, 6144)
        val machine = MachineInfo("Windows 11", "", 0, 31L shl 29)
        val summary = machineSummary(snapshot.copy(gpus = listOf(integrated, discrete), machine = machine))
        assertEquals(listOf("Windows 11", "15.5 GiB RAM", "Intel UHD", "RTX 2060"), summary.split("·").map(String::trim))
    }

    @Test
    fun omitsUnavailableSystemFieldsWhileReportingMissingGpu() {
        val missingGpu = tr("No GPU detected", "GPU no detectada")
        assertEquals(missingGpu, machineSummary(snapshot))
        val machine = MachineInfo(" ", "Apple M3", -1, -1)
        assertEquals(listOf("Apple M3", missingGpu), machineSummary(snapshot.copy(machine = machine)).split("·").map(String::trim))
    }
}
