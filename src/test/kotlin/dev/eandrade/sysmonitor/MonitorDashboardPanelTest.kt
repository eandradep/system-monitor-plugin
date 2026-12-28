package dev.eandrade.sysmonitor

import java.awt.Container
import javax.swing.*
import org.junit.Assert.*
import org.junit.Test

class MonitorDashboardPanelTest {
    private fun Container.descendants(): List<java.awt.Component> =
        components.flatMap { listOf(it) + if (it is Container) it.descendants() else emptyList() }

    @Test
    fun displaysSensorUnitsAndSwitchesToLocalModels() {
        SwingUtilities.invokeAndWait {
            val panel = MonitorDashboardPanel()
            val gpu = GpuStats("a", 0, "GPU A", 45, 512, 1024, Cooling(38.0, fanPercent = 0))
            panel.accept(
                MonitorSnapshot(
                    20, 50, NetworkStats(0, 0), listOf(gpu),
                    cpuCooling = Cooling(52.5, rpm = 940),
                    boardFans = mapOf("CPU_FAN" to 940, "FAN1" to 876),
                    machine = MachineInfo("Windows 11", "Ryzen 5", 12, 32L shl 30),
                    ollamaStatus = OllamaStatus(true, true, listOf("local:7b")),
                ), 1000,
            )
            val labels = panel.descendants().filterIsInstance<JLabel>().mapNotNull { it.text }
            assertTrue("Temp. 52.5 °C" in labels)
            assertTrue(labels.any { "Windows 11" in it && "Ryzen 5" in it && "32 GiB RAM" in it && "GPU A" in it })
            assertTrue(labels.any { "CPU_FAN" in it && "940 RPM" in it && "FAN1" in it })
            assertTrue(labels.any { "38.0 °C" in it && tr("Fan 0%", "Ventilador 0%") in it })
            assertTrue(labels.any { "FAN1" in it && "876 RPM" in it })
            val tabs = panel.descendants().filterIsInstance<JTabbedPane>().first()
            assertEquals(tr("Resources", "Recursos"), tabs.getTitleAt(0))
            panel.selectAi(true)
            assertEquals(tr("AI models", "Modelos de IA"), tabs.getTitleAt(tabs.selectedIndex))
            panel.selectAi(false)
            assertEquals(0, tabs.selectedIndex)
            panel.dispose()
        }
    }

    @Test
    fun missingFanDoesNotAddPlaceholderAndHeaderHandlesMissingData() {
        SwingUtilities.invokeAndWait {
            val panel = MonitorDashboardPanel()
            val snapshot = MonitorSnapshot(45, 50, NetworkStats(0, 0), emptyList(),
                cpuCooling = Cooling(42.0), machine = MachineInfo("macOS", "Apple M2", 8, -1))
            panel.accept(snapshot, 0)
            val labels = panel.descendants().filterIsInstance<JLabel>()
            assertTrue(labels.any { it.text == "Temp. 42.0 °C" })
            assertFalse(labels.any { it.text?.contains(tr("Fan n/a", "Ventilador n/d")) == true })
            val summary = labels.single { it.text?.startsWith("macOS") == true }
            assertEquals(summary.text, summary.toolTipText)
            assertTrue("Apple M2" in summary.text && "8 " in summary.text && "GiB" !in summary.text)
            panel.dispose()
        }
    }

    @Test
    fun pausePreservesHistoryAndResumesWithCurrentDevices() {
        SwingUtilities.invokeAndWait {
            val panel = MonitorDashboardPanel()
            fun labels() = panel.descendants().filterIsInstance<JLabel>().map { it.text }
            val pause = panel.descendants().filterIsInstance<JToggleButton>().single { it.text == tr("Pause", "Pausar") }
            val period = panel.descendants().filterIsInstance<JComboBox<*>>().single()
            val gpu = GpuStats("a", 0, "GPU A", 45, 512, 1024)
            val sample = MonitorSnapshot(80, 40, NetworkStats(1024, 0), listOf(gpu))
            panel.accept(sample, 0)
            assertTrue("GPU A" in labels())
            assertTrue("↓ 1.0 KiB/s" in labels())
            pause.doClick(0)
            panel.accept(sample.copy(cpuPercent = 60, gpus = emptyList()), 65_000)
            panel.accept(sample.copy(cpuPercent = 20, gpus = emptyList()), 70_000)
            assertTrue("GPU A" in labels())
            assertEquals(tr("Resume", "Reanudar"), pause.text)
            assertTrue(tr("Paused", "Vista en pausa") in labels())
            pause.doClick(0)
            assertFalse("GPU A" in labels())
            assertTrue(tr("Average 40%", "Media 40%") in labels())
            period.selectedIndex = 1
            assertTrue(tr("Average 53%", "Media 53%") in labels())
            panel.accept(sample.copy(gpus = listOf(gpu.copy(id = "b", name = "GPU B"))), 75_000)
            assertTrue("GPU B" in labels())
            panel.dispose()
        }
    }
}
