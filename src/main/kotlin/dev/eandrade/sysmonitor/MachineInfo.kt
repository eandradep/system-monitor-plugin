package dev.eandrade.sysmonitor

import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

data class MachineInfo(val os: String, val cpu: String, val threads: Int, val ramBytes: Long)

internal fun readMachineInfo(): MachineInfo {
    val system = ManagementFactory.getOperatingSystemMXBean()
    val (os, cpu) = machineNames(system.name, system.version, system.arch, ::readMachineFile, ::machineCommand)
    val memory = runCatching { (system as? OperatingSystemMXBean)?.totalMemorySize }.getOrNull()
    return MachineInfo(os, cpu, system.availableProcessors, memory ?: -1L)
}

internal fun machineNames(
    os: String,
    version: String,
    architecture: String,
    readFile: (String) -> String?,
    command: (List<String>) -> String?,
): Pair<String, String> {
    var platform = os
    val processor = when {
        os.startsWith("Windows", ignoreCase = true) -> {
            val registry = command(listOf(
                "reg.exe", "query", """HKLM\HARDWARE\DESCRIPTION\System\CentralProcessor\0""", "/v", "ProcessorNameString",
            ))
            Regex("""(?im)^\s*ProcessorNameString\s+REG_SZ\s+(.+)$""").find(registry.orEmpty())?.groupValues?.get(1)
        }
        os.startsWith("Mac", ignoreCase = true) || os.equals("Darwin", ignoreCase = true) -> {
            platform = if (os.equals("Darwin", ignoreCase = true)) "macOS" else "macOS $version".trim()
            command(listOf("/usr/sbin/sysctl", "-n", "machdep.cpu.brand_string"))
        }
        os.equals("Linux", ignoreCase = true) -> {
            val release = readFile("/etc/os-release") ?: readFile("/usr/lib/os-release")
            val fields = release.orEmpty().lineSequence().filter { '=' in it }.associate {
                it.substringBefore('=') to it.substringAfter('=').trim().removeSurrounding("\"").removeSurrounding("'")
            }
            platform = fields["PRETTY_NAME"].orEmpty().ifBlank { fields["NAME"].orEmpty().ifBlank { os } }
            val info = readFile("/proc/cpuinfo").orEmpty()
            // ARM may expose a named Processor, while lowercase processor is normally a numeric index.
            listOf("model name", "Processor", "Hardware", "cpu model").firstNotNullOfOrNull { key ->
                info.lineSequence().firstOrNull { it.substringBefore(':').trim() == key && ':' in it }
                    ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() && it.toIntOrNull() == null }
            }
        }
        else -> null
    }
    val model = processor.orEmpty().trim().replace(Regex("""\s+"""), " ").ifBlank { architecture }
    return platform to model
}

private fun readMachineFile(path: String): String? = runCatching {
    Files.newInputStream(Path.of(path)).use { it.readNBytes(64 * 1024).toString(Charsets.UTF_8) }
}.getOrNull()

private fun machineCommand(args: List<String>): String? {
    return try {
        val command = if (args.first() == "reg.exe") {
            val systemRoot = System.getenv("SystemRoot") ?: return null
            listOf(Path.of(systemRoot, "System32", "reg.exe").toString()) + args.drop(1)
        } else args
        val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return null
            process.inputStream.bufferedReader().use { it.readText() }
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    } catch (_: java.io.IOException) {
        null
    }
}
