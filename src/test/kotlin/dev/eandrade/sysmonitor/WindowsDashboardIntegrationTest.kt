package dev.eandrade.sysmonitor

import java.awt.Container
import javax.swing.JLabel
import javax.swing.SwingUtilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsDashboardIntegrationTest {
    @Test
    fun displaysWindowsPackageTemperatureAndOnlyMotherboardFanChannels() {
        val sensors = parseWindowsSensors("""[
            {"SensorType":"Temperature","Identifier":"/intelcpu/0/temperature/1","Name":"CPU Package","Value":58.5},
            {"SensorType":"Fan","Identifier":"/lpc/nct6799/0/fan/0","Name":"CPU_FAN","Value":935},
            {"SensorType":"Fan","Identifier":"/gpu-nvidia/0/fan/0","Name":"GPU_FAN","Value":1880}
        ]""")
        val snapshot = MonitorSnapshot(18, 40, NetworkStats(0, 0), emptyList(),
            cpuCooling = sensors.cpu, boardFans = sensors.fans)
        SwingUtilities.invokeAndWait {
            val panel = MonitorDashboardPanel()
            try {
                panel.accept(snapshot, 1000)
                val labels = labelsIn(panel)
                assertTrue("Temp. 58.5 °C" in labels)
                val footer = labels.single { "CPU_FAN" in it }
                assertTrue("935 RPM" in footer)
                assertFalse(labels.any { "GPU_FAN" in it || "1880 RPM" in it })
                panel.accept(snapshot.copy(cpuCooling = Cooling(), boardFans = emptyMap()), 3000)
                assertEquals(0, labelsIn(panel).count { "CPU_FAN" in it || "58.5 °C" in it })
            } finally {
                panel.dispose()
            }
        }
    }

    private fun labelsIn(container: Container): List<String> =
        container.components.flatMap { child ->
            when (child) {
                is JLabel -> listOfNotNull(child.text)
                is Container -> labelsIn(child)
                else -> emptyList()
            }
        }
}
