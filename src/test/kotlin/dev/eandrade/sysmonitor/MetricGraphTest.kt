package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class MetricGraphTest {
    @Test
    fun networkUsesSharedPeakAndKeepsNonzeroScaleWhileIdle() {
        val points = listOf(MetricPoint(0, 100, 300), MetricPoint(2000, 200, -1))
        assertEquals(300L, graphMaximum(points, network = true))
        assertEquals(1L, graphMaximum(listOf(MetricPoint(0, -1, 0)), network = true))
        assertEquals(100L, graphMaximum(listOf(MetricPoint(0, 32, 67)), network = false))
    }

    @Test
    fun positionsUseElapsedTimeEvenWhenSamplesAreIrregular() {
        assertEquals(0.0, graphPosition(5000, 65000, 60), 0.0001)
        assertEquals(0.75, graphPosition(50000, 65000, 60), 0.0001)
        assertEquals(1.0, graphPosition(65000, 65000, 60), 0.0001)
    }
}
