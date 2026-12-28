package dev.eandrade.sysmonitor

import kotlin.math.roundToLong

internal data class MetricPoint(val time: Long, val first: Long, val second: Long = -1)

internal class MetricHistory {
    private val points = ArrayDeque<MetricPoint>()

    fun add(point: MetricPoint) {
        // Restart the timeline if the system clock moves backwards.
        if (points.isNotEmpty() && point.time < points.last().time) points.clear()
        points.addLast(point)
        val cutoff = point.time - 300_000L
        while (points.first().time < cutoff) points.removeFirst()
    }

    fun window(seconds: Int): List<MetricPoint> {
        val latest = points.lastOrNull() ?: return emptyList()
        val cutoff = latest.time - seconds * 1_000L
        return points.filter { it.time >= cutoff }
    }
}

internal fun GpuStats.vramPercent(): Long {
    if (memoryUsedMiB < 0 || memoryTotalMiB <= 0) return -1
    return (memoryUsedMiB * 100.0 / memoryTotalMiB).roundToLong().coerceAtMost(100)
}
