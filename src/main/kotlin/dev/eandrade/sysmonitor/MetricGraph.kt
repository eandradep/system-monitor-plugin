package dev.eandrade.sysmonitor

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.JComponent
import javax.swing.UIManager
import kotlin.math.abs
import kotlin.math.roundToInt

internal val primaryLine = Color(0x3985E6)
internal val secondaryLine = Color(0xE58B26)

internal fun graphMaximum(points: List<MetricPoint>, network: Boolean): Long =
    if (network) points.fold(1L) { peak, point -> maxOf(peak, point.first, point.second) } else 100L

internal fun graphPosition(time: Long, end: Long, seconds: Int): Double =
    1.0 - (end - time) / (seconds * 1000.0)

internal class MetricGraph(val network: Boolean, val dual: Boolean) : JComponent() {
    private var points = emptyList<MetricPoint>()
    private var seconds = 60
    private var maximum = 100L
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    init {
        preferredSize = Dimension(220, 105)
        minimumSize = Dimension(120, 72)
        toolTipText = ""
    }

    fun showPoints(points: List<MetricPoint>, seconds: Int) {
        this.points = points
        this.seconds = seconds
        maximum = graphMaximum(points, network)
        repaint()
    }

    private fun x(point: MetricPoint) =
        4 + ((width - 8) * graphPosition(point.time, points.last().time, seconds)).roundToInt()

    private fun label(value: Long) = when {
        value < 0 -> tr("n/a", "n/d")
        network -> formatRate(value)
        else -> "$value%"
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val point = points.minByOrNull { abs(x(it) - event.x) } ?: return null
        if (abs(x(point) - event.x) > 10) return null
        val values = when {
            network -> "↓ ${label(point.first)}   ↑ ${label(point.second)}"
            dual -> "GPU ${label(point.first)}   VRAM ${label(point.second)}"
            else -> label(point.first)
        }
        return clock.format(Instant.ofEpochMilli(point.time)) + "   " + values
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.font = g.font.deriveFont((g.font.size2D - 2f).coerceAtLeast(10f))
            val top = g.fontMetrics.height + 2
            val bottom = height - top
            if (bottom <= top || width <= 8) return
            g.color = UIManager.getColor("Label.disabledForeground") ?: Color.GRAY
            g.drawString(label(maximum), 4, g.fontMetrics.ascent)
            val span = if (seconds % 60 == 0) "−${seconds / 60} min" else "−$seconds s"
            val baseline = height - g.fontMetrics.descent
            g.drawString(span, 4, baseline)
            g.drawString("0 s", width - 4 - g.fontMetrics.stringWidth("0 s"), baseline)
            g.color = Color(128, 128, 128, 49)
            for (i in 0..4) {
                val y = top + (bottom - top) * i / 4
                g.drawLine(4, y, width - 4, y)
                val column = 4 + (width - 8) * i / 4
                g.drawLine(column, top, column, bottom)
            }
            g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            fun series(color: Color, reading: (MetricPoint) -> Long) {
                g.color = color
                val path = Path2D.Double()
                var connected = false
                for (point in points) {
                    val value = reading(point)
                    if (value < 0) {
                        connected = false
                        continue
                    }
                    val px = x(point).toDouble()
                    val py = bottom - (bottom - top) * (value.coerceAtMost(maximum).toDouble() / maximum)
                    if (connected) path.lineTo(px, py) else path.moveTo(px, py)
                    if (!connected || point === points.last()) {
                        g.fillOval(px.toInt() - 2, py.roundToInt() - 2, 4, 4)
                    }
                    connected = true
                }
                g.draw(path)
            }
            series(primaryLine) { it.first }
            if (dual) series(secondaryLine) { it.second }
        } finally {
            g.dispose()
        }
    }
}
