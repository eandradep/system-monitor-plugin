package dev.eandrade.sysmonitor

/** Supplies metrics whose collection depends on the operating system. */
internal interface PlatformMetricsProvider {
    fun ramPercent(): Int
    fun network(): NetworkStats
    fun gpus(): List<GpuStats>
    fun processorSensors(): Cooling = Cooling()
    fun motherboardFans(): Map<String, Int> = emptyMap()
}

/** Linux's procfs, sysfs and driver-backed readings, kept behind the platform boundary. */
internal class LinuxMetricsProvider(
    private val ramReader: () -> Int,
    private val networkReader: () -> NetworkStats,
    private val gpuReader: () -> List<GpuStats>,
) : PlatformMetricsProvider {
    override fun processorSensors() = cpuCooling()
    override fun motherboardFans() = boardFans()
    override fun ramPercent() = ramReader()
    override fun network() = networkReader()
    override fun gpus() = gpuReader()
}

/** Uses portable JDK memory data while network and GPU collectors await a native provider. */
internal class PortableMetricsProvider(private val ramReader: () -> Int) : PlatformMetricsProvider {
    override fun ramPercent() = ramReader()
    override fun network() = NetworkStats(-1, -1)
    override fun gpus() = emptyList<GpuStats>()
}

internal class NativeMetricsProvider(
    private val ramReader: () -> Int,
    private val networkReader: () -> NetworkStats,
    private val gpuReader: () -> List<GpuStats>,
    private val fansReader: () -> Map<String, Int> = { emptyMap() },
    private val coolingReader: () -> Cooling = { Cooling() },
) : PlatformMetricsProvider {
    override fun motherboardFans() = fansReader()
    override fun processorSensors() = coolingReader()
    override fun ramPercent() = ramReader()
    override fun network() = networkReader()
    override fun gpus() = gpuReader()
}

internal fun platformMetricsProvider(
    osName: String,
    linux: PlatformMetricsProvider,
    portable: PlatformMetricsProvider,
    windows: PlatformMetricsProvider = portable,
    macos: PlatformMetricsProvider = portable,
): PlatformMetricsProvider = when {
    osName.contains("linux", ignoreCase = true) -> linux
    osName.contains("windows", ignoreCase = true) -> windows
    osName.contains("mac", ignoreCase = true) || osName.contains("darwin", ignoreCase = true) -> macos
    else -> portable
}
