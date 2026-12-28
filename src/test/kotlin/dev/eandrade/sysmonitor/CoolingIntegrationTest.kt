package dev.eandrade.sysmonitor

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoolingIntegrationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun nativeProvidersRouteTemperaturesAndTooltipsByDevice() {
        val fallback = PortableMetricsProvider { 40 }
        val win = NativeMetricsProvider({ 40 }, { NetworkStats(0, 0) }, { emptyList() }) { Cooling(52.0, 900) }
        val mac = NativeMetricsProvider({ 40 }, { NetworkStats(0, 0) }, { emptyList() }, { mapOf("FAN1" to 800) }) { Cooling(44.0) }
        fun provider(os: String) = platformMetricsProvider(os, fallback, fallback, win, mac)
        assertEquals(44.0, provider("Darwin").processorSensors().temperatureC)
        assertEquals(800, provider("Mac OS X").motherboardFans()["FAN1"])
        val gpu = GpuStats("nvidia-0", 0, "RTX", 20, 1, 2, Cooling(38.0, fanPercent = 0))
        val sample = MonitorSnapshot(30, 40, NetworkStats(0, 0), listOf(gpu),
            cpuCooling = provider("Windows 11").processorSensors())
        assertEquals("CPU · 30% · 52.0 °C · 900 RPM", resourceTooltip(sample, 0))
        assertEquals(tr("RTX · 20% · 38.0 °C · Fan 0%", "RTX · 20% · 38.0 °C · Ventilador 0%"), resourceTooltip(sample, 2))
        assertEquals(null, resourceTooltip(sample, 3))
    }

    @Test
    fun readsNvidiaTemperatureAndFanPercentWithoutInventingRpm() {
        val gpus = SystemStats.parseNvidiaGpus(
            """
            0, 42, 512, 6144, 57, 31, NVIDIA GeForce RTX 2060
            1, 0, 0, 16384, 39.5, 0, "GPU, secondary"
            """.trimIndent(),
        )

        assertEquals(GpuStats("nvidia-0", 0, "NVIDIA GeForce RTX 2060", 42, 512, 6144,
            Cooling(temperatureC = 57.0, fanPercent = 31)), gpus.first())
        assertEquals("GPU, secondary", gpus.last().name)
        assertEquals(Cooling(temperatureC = 39.5, fanPercent = 0), gpus.last().cooling)
    }

    @Test
    fun unsupportedSensorsKeepGpuAndInvalidRowsAreIgnored() {
        val gpus = SystemStats.parseNvidiaGpus(
            """
            Warning: some sensors disabled
            unavailable, 42, 512, 6144, 57, 31, GPU
            0, 89, 4096, 8192, [N/A], [Not Supported], NVIDIA A100
            1, N/A, N/A, N/A, NaN, -1, NVIDIA GPU
            """.trimIndent(),
        )

        assertEquals(2, gpus.size)
        assertEquals(89, gpus.first().utilizationPercent)
        assertEquals(4096L, gpus.first().memoryUsedMiB)
        assertEquals(-1, gpus.last().utilizationPercent)
        assertEquals(listOf(Cooling(), Cooling()), gpus.map { it.cooling })
    }

    @Test
    fun amdUsesCoolingSensorsBelongingToItsDevice() {
        val device = folder.newFolder("card2", "device").toPath()
        Files.writeString(device.resolve("vendor"), "0x1002")
        val monitor = Files.createDirectories(device.resolve("hwmon/hwmon4"))
        Files.writeString(monitor.resolve("name"), "amdgpu")
        Files.writeString(monitor.resolve("temp1_label"), "edge")
        Files.writeString(monitor.resolve("temp1_input"), "57000")
        Files.writeString(monitor.resolve("fan1_input"), "1250")

        val gpu = SystemStats.amdGpus(folder.root.toPath()).single()
        assertEquals(Cooling(temperatureC = 57.0, rpm = 1250), gpu.cooling)
    }
}
