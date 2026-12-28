package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricHistoryTest {
    @Test
    fun windowUsesElapsedMillisecondsIncludingExactBoundary() {
        val history = MetricHistory()
        assertTrue(history.window(60).isEmpty())
        val first = MetricPoint(1_000, 55, 32)
        val latest = MetricPoint(61_000, -1, 0)
        history.add(MetricPoint(999, 20))
        history.add(first)
        history.add(latest)

        assertEquals(listOf(first, latest), history.window(60))
        assertEquals(listOf(latest), history.window(30))
        assertEquals(3, history.window(300).size)
    }

    @Test
    fun discardsReadingsOlderThanFiveMinutesAndRestartsOnClockRollback() {
        val history = MetricHistory()
        history.add(MetricPoint(0, 1))
        history.add(MetricPoint(1, 2))
        history.add(MetricPoint(300_001, 3))
        assertEquals(listOf(2L, 3L), history.window(600).map { it.first })

        history.add(MetricPoint(100, 4))
        assertEquals(listOf(MetricPoint(100, 4)), history.window(300))
    }

    @Test
    fun vramUsageDistinguishesMissingReadingsFromIdleAndBoundsPercentages() {
        fun percent(used: Long, total: Long) = GpuStats("gpu", 0, "GPU", 0, used, total).vramPercent()

        assertEquals(-1L, percent(-1, 16))
        assertEquals(-1L, percent(1, 0))
        assertEquals(-1L, percent(1, -1))
        assertEquals(0L, percent(0, 16))
        assertEquals(67L, percent(2, 3))
        assertEquals(100L, percent(17, 16))
    }
}
