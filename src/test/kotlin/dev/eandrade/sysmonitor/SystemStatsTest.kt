package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

class SystemStatsTest {
    @Test
    fun readsAmdUtilizationAndVramFromSysfs() {
        withTemporaryDrmRoot { root ->
            val device = root.resolve("card3/device")
            Files.createDirectories(device)
            write(device, "vendor", "0x1002\n")
            write(device, "product_name", "Radeon RX 7900 XT\n")
            write(device, "gpu_busy_percent", "42\n")
            write(device, "mem_info_vram_used", (2L * 1024 * 1024 * 1024).toString())
            write(device, "mem_info_vram_total", (20L * 1024 * 1024 * 1024).toString())

            val gpu = SystemStats.amdGpus(root).single()

            assertEquals("amd-card3", gpu.id)
            assertEquals("Radeon RX 7900 XT", gpu.name)
            assertEquals(42, gpu.utilizationPercent)
            assertEquals(2048L, gpu.memoryUsedMiB)
            assertEquals(20480L, gpu.memoryTotalMiB)
        }
    }

    @Test
    fun ignoresNonAmdDisplayDevicesAndToleratesMissingMetrics() {
        withTemporaryDrmRoot { root ->
            val intel = root.resolve("card0/device")
            Files.createDirectories(intel)
            write(intel, "vendor", "0x8086")

            val amd = root.resolve("card2/device")
            Files.createDirectories(amd)
            write(amd, "vendor", "0x1002")
            write(amd, "product_name", "Radeon RX 6400")

            val integrated = root.resolve("card4/device")
            Files.createDirectories(integrated)
            write(integrated, "vendor", "0x1002")
            write(integrated, "product_name", "AMD Radeon Graphics")
            write(integrated, "mem_info_vram_total", (512L * 1024 * 1024).toString())

            val integratedVega = root.resolve("card5/device")
            Files.createDirectories(integratedVega)
            write(integratedVega, "vendor", "0x1002")
            write(integratedVega, "product_name", "Radeon RX Vega 11 Graphics")
            write(integratedVega, "mem_info_vram_total", (4L * 1024 * 1024 * 1024).toString())

            val gpus = SystemStats.amdGpus(root)

            assertEquals(3, gpus.size)
            val discrete = gpus.single { it.id == "amd-card2" }
            assertEquals("Radeon RX 6400", discrete.name)
            assertEquals(-1, discrete.utilizationPercent)
            assertEquals(-1L, discrete.memoryUsedMiB)
            assertTrue(gpus.any { it.name == "AMD Radeon Graphics" })
            assertTrue(gpus.any { it.name == "Radeon RX Vega 11 Graphics" })
        }
    }

    @Test
    fun includesAmdDevicesWithoutProductName() {
        withTemporaryDrmRoot { root ->
            val device = root.resolve("card1/device")
            Files.createDirectories(device)
            write(device, "vendor", "0x1002")
            write(device, "mem_info_vram_total", (4L * 1024 * 1024 * 1024).toString())

            assertEquals(1, SystemStats.amdGpus(root).size)
        }
    }

    @Test
    fun parsesIntelGpuTopBusyValues() {
        val output = """[
            { "engines": { "Render/3D": { "busy": 13.5 }, "Video": { "busy": 5.0 } } },
            { "engines": { "Render/3D": { "busy": 71.8 }, "Video": { "busy": 0.0 } } }
        ]"""

        assertEquals(71, SystemStats.parseIntelGpuUtilization(output))
    }

    @Test
    fun returnsNoAmdCardsWhenDrmSysfsRootIsAbsent() {
        withTemporaryDrmRoot { root ->
            val missingRoot = root.resolve("missing")

            assertTrue(SystemStats.amdGpus(missingRoot).isEmpty())
        }
    }

    private fun withTemporaryDrmRoot(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("amd-drm-fixture")
        try {
            block(root)
        } finally {
            Files.walk(root).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun write(directory: Path, name: String, value: String) {
        Files.writeString(directory.resolve(name), value)
    }
}
