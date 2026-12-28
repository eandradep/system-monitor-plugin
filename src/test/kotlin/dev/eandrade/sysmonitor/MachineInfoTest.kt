package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class MachineInfoTest {
    @Test
    fun windowsUsesProcessorRegistryValueAndNormalizesSpaces() {
        val result = machineNames("Windows 11", "10.0", "amd64", { error("Unexpected file") }) { args ->
            assertEquals("ProcessorNameString", args.last())
            "HKEY_LOCAL_MACHINE\\HARDWARE\r\n    ProcessorNameString    REG_SZ    Intel(R)   Core(TM) i7-12700H  \r\n"
        }
        assertEquals("Windows 11" to "Intel(R) Core(TM) i7-12700H", result)
    }

    @Test
    fun macUsesProductVersionAndCpuBrand() {
        val result = machineNames("Mac OS X", "15.1", "aarch64", { null }) { args ->
            assertEquals(listOf("/usr/sbin/sysctl", "-n", "machdep.cpu.brand_string"), args)
            "Apple M3 Pro\n"
        }
        assertEquals("macOS 15.1" to "Apple M3 Pro", result)
    }

    @Test
    fun linuxUsesDistributionAndCpuWithoutNumericIndexOrSerial() {
        val files = mapOf(
            "/etc/os-release" to "NAME=Fedora\nPRETTY_NAME=\"Fedora Linux 42\"",
            "/proc/cpuinfo" to "processor : 0\nmodel name\t: AMD Ryzen 7\nSerial : ignored",
        )
        assertEquals("Fedora Linux 42" to "AMD Ryzen 7", machineNames("Linux", "", "amd64", files::get) { null })
    }

    @Test
    fun armUsesAlternateReleasePathAndHardwareName() {
        val files = mapOf(
            "/usr/lib/os-release" to "NAME='Debian GNU/Linux'",
            "/proc/cpuinfo" to "processor : 0\nHardware : BCM2711\nSerial : ignored",
        )
        assertEquals("Debian GNU/Linux" to "BCM2711", machineNames("Linux", "", "aarch64", files::get) { null })
    }

    @Test
    fun missingToolsOrFilesFallBackToArchitecture() {
        for (os in listOf("Linux", "Windows 10", "FreeBSD")) {
            assertEquals(os to "amd64", machineNames(os, "", "amd64", { null }) { null })
        }
    }
}
