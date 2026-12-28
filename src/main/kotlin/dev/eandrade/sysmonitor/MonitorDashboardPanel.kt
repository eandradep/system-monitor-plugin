package dev.eandrade.sysmonitor

import com.intellij.openapi.Disposable
import java.awt.*
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.geom.Arc2D
import java.util.Locale
import javax.swing.*

internal class MonitorDashboardPanel : JPanel(BorderLayout(0, 8)), Disposable {
    private val cpu = ResourceCard("CPU")
    private val ram = ResourceCard("RAM")
    private val network = ResourceCard(tr("Network", "Red"), network = true)
    private val gpus = linkedMapOf<String, ResourceCard>()
    private var displayedIds = emptyList<String>()
    private val layoutGrid = GridLayout(0, 1, 12, 12)
    private val grid = JPanel(layoutGrid)
    private val scroll = JScrollPane(grid)
    private val ai = AiDashboard()
    private val tabs = JTabbedPane()
    private val fans = JLabel()
    private val period = JComboBox(arrayOf("1 min", "5 min"))
    private val pause = JToggleButton(tr("Pause", "Pausar"))
    private val machine = JLabel().apply {
        putClientProperty("html.disable", true)
        minimumSize = Dimension(0, 0)
    }
    private val status = JLabel(tr("Waiting for data…", "Esperando datos…"))
    private var subscription: Disposable? = null
    private var latest: MonitorSnapshot? = null

    init {
        border = BorderFactory.createEmptyBorder(8, 12, 10, 12)
        val controls = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))
        period.accessibleContext.accessibleName = tr("Chart time range", "Intervalo del gráfico")
        controls.add(period)
        controls.add(pause)
        val header = JPanel(BorderLayout(10, 0))
        status.font = status.font.deriveFont(Font.BOLD)
        header.add(status, BorderLayout.WEST)
        header.add(machine, BorderLayout.CENTER)
        header.add(controls, BorderLayout.EAST)
        add(header, BorderLayout.NORTH)
        scroll.border = null
        scroll.verticalScrollBar.unitIncrement = 24
        scroll.viewport.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = resizeGrid()
        })
        val resources = JPanel(BorderLayout(0, 6))
        resources.add(scroll, BorderLayout.CENTER)
        fans.isVisible = false
        resources.add(fans, BorderLayout.SOUTH)
        tabs.addTab(tr("Resources", "Recursos"), resources)
        tabs.addTab(tr("AI models", "Modelos de IA"), JScrollPane(ai).apply {
            border = null
            verticalScrollBar.unitIncrement = 24
        })
        tabs.addChangeListener { period.isVisible = tabs.selectedIndex == 0 }
        add(tabs, BorderLayout.CENTER)
        rebuild()
        period.addActionListener { render() }
        pause.addActionListener {
            period.isEnabled = !pause.isSelected
            pause.text = if (pause.isSelected) tr("Resume", "Reanudar") else tr("Pause", "Pausar")
            render()
        }
    }

    fun selectAi(selected: Boolean) {
        tabs.selectedIndex = if (selected) 1 else 0
    }

    private fun resizeGrid() {
        val columns = ((scroll.viewport.width + 12) / 292).coerceIn(1, grid.componentCount)
        if (layoutGrid.columns != columns) {
            layoutGrid.columns = columns
            grid.revalidate()
        }
    }

    private fun rebuild() {
        grid.removeAll()
        grid.add(cpu)
        grid.add(ram)
        displayedIds.forEach { grid.add(gpus.getValue(it)) }
        grid.add(network)
        resizeGrid()
        grid.revalidate()
        grid.repaint()
    }

    fun start() {
        subscription = MonitorDataFeed.subscribe { accept(it, System.currentTimeMillis()) }
    }

    internal fun accept(snapshot: MonitorSnapshot, time: Long) {
        latest = snapshot
        cpu.record(MetricPoint(time, snapshot.cpuPercent.toLong()))
        ram.record(MetricPoint(time, snapshot.ramPercent.toLong()))
        network.record(MetricPoint(time, snapshot.network.receivedBytesPerSecond, snapshot.network.transmittedBytesPerSecond))
        snapshot.gpus.forEach { gpu ->
            val card = gpus.getOrPut(gpu.id) { ResourceCard("GPU", gpu = true) }
            card.record(MetricPoint(time, gpu.utilizationPercent.toLong(), gpu.vramPercent()))
        }
        if (!pause.isSelected) render()
    }

    private fun render() {
        if (pause.isSelected) {
            status.text = tr("Paused", "Vista en pausa")
            return
        }
        val snapshot = latest ?: run {
            status.text = tr("Waiting for data…", "Esperando datos…")
            return
        }
        val seconds = if (period.selectedIndex == 0) 60 else 300
        status.text = tr("Live", "En vivo")
        machine.text = machineSummary(snapshot)
        machine.toolTipText = machine.text
        val ids = snapshot.gpus.map { it.id }
        gpus.keys.retainAll(ids.toSet())
        if (ids != displayedIds) {
            displayedIds = ids
            rebuild()
        }
        ai.updateSnapshot(snapshot)
        fans.isVisible = snapshot.boardFans.isNotEmpty()
        fans.text = snapshot.boardFans.entries.joinToString("    ·    ", tr("Motherboard    ", "Placa    ")) { (channel, rpm) ->
            "$channel  $rpm RPM"
        }
        fans.toolTipText = fans.text
        cpu.render(seconds, cooling = snapshot.cpuCooling)
        ram.render(seconds)
        network.render(seconds)
        snapshot.gpus.forEachIndexed { index, gpu ->
            gpus.getValue(gpu.id).render(seconds, gpu, "G${index + 1}")
        }
    }

    override fun dispose() {
        subscription?.dispose()
        subscription = null
    }
}

internal fun machineSummary(snapshot: MonitorSnapshot): String = buildList {
    snapshot.machine?.let { info ->
        if (info.os.isNotBlank()) add(info.os)
        if (info.cpu.isNotBlank()) add(info.cpu)
        if (info.threads > 0) add("${info.threads} " + tr("threads", "hilos"))
        if (info.ramBytes > 0) {
            val gib = String.format(Locale.ROOT, "%.1f", info.ramBytes / 1073741824.0).removeSuffix(".0")
            add("$gib GiB RAM")
        }
    }
    if (snapshot.gpus.isEmpty()) add(tr("No GPU detected", "GPU no detectada"))
    else addAll(snapshot.gpus.map { it.name })
}.joinToString("  ·  ")

private class ResourceCard(
    private val title: String,
    private val network: Boolean = false,
    private val gpu: Boolean = false,
) : JPanel(BorderLayout(0, 6)) {
    private val history = MetricHistory()
    private val graph = MetricGraph(network, network || gpu)
    private val heading = JLabel(title)
    private val value = JLabel("—")
    private val first = JLabel()
    private val second = JLabel()
    private val ring = ResourceRing()
    private val sensors = JLabel()

    init {
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(128, 128, 128, 75)),
            BorderFactory.createEmptyBorder(10, 12, 10, 12),
        )
        val header = JPanel(BorderLayout(8, 0))
        if (!network) header.add(ring, BorderLayout.WEST)
        heading.font = heading.font.deriveFont(Font.BOLD)
        header.add(heading, BorderLayout.CENTER)
        value.font = value.font.deriveFont(Font.BOLD, value.font.size2D + 2)
        header.add(value, BorderLayout.EAST)
        val top = JPanel(BorderLayout(0, 5))
        top.add(header, BorderLayout.NORTH)
        if (gpu || title == "CPU") top.add(sensors, BorderLayout.SOUTH)
        add(top, BorderLayout.NORTH)
        add(graph, BorderLayout.CENTER)
        val footer = JPanel(BorderLayout(6, 0))
        footer.add(first, BorderLayout.WEST)
        footer.add(second, BorderLayout.CENTER)
        second.horizontalAlignment = SwingConstants.RIGHT
        add(footer, BorderLayout.SOUTH)
    }

    override fun getPreferredSize() = Dimension(260, super.getPreferredSize().height)

    fun record(point: MetricPoint) = history.add(point)

    fun render(seconds: Int, device: GpuStats? = null, label: String = title, cooling: Cooling? = device?.cooling) {
        if (cooling != null) {
            val temperature = cooling.temperatureC?.let { String.format(Locale.ROOT, "%.1f °C", it) } ?: tr("n/a", "n/d")
            val fan = cooling.rpm?.let { "$it RPM" } ?: cooling.fanPercent?.let { "$it%" }
            sensors.text = if (gpu && fan != null) {
                tr("Temp. $temperature    ·    Fan $fan", "Temp. $temperature    ·    Ventilador $fan")
            } else "Temp. $temperature"
            sensors.toolTipText = sensors.text
        }
        val points = history.window(seconds)
        val now = points.last()
        graph.showPoints(points, seconds)
        if (network) {
            value.text = "↓↑"
            first.foreground = primaryLine
            second.foreground = secondaryLine
            first.text = "↓ " + formatRate(now.first)
            second.text = "↑ " + formatRate(now.second)
            return
        }
        ring.label = label
        ring.percent = now.first.toInt()
        ring.repaint()
        value.text = formatPercent(ring.percent)
        if (device != null) {
            heading.text = device.name
            heading.toolTipText = device.name
            first.foreground = primaryLine
            second.foreground = secondaryLine
            first.text = "GPU"
            second.text = if (now.second < 0) tr("VRAM n/a", "VRAM n/d") else String.format(
                Locale.ROOT, "VRAM %d%% · %.1f / %.1f GiB", now.second,
                device.memoryUsedMiB / 1024.0, device.memoryTotalMiB / 1024.0,
            )
            second.toolTipText = second.text
        } else {
            heading.text = if (title == "CPU") tr("Processor", "Procesador") else tr("Memory", "Memoria")
            val valid = points.map { it.first }.filter { it >= 0 }
            first.text = tr("Average ", "Media ") + formatPercent(if (valid.isEmpty()) -1 else Math.round(valid.average()).toInt())
            second.text = tr("Peak ", "Pico ") + formatPercent(valid.maxOrNull()?.toInt() ?: -1)
        }
    }
}

private class ResourceRing : JComponent() {
    var label = ""
    var percent = -1

    init {
        preferredSize = Dimension(32, 32)
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.stroke = BasicStroke(3f)
        g.color = Color(128, 128, 128, 70)
        g.drawOval(2, 2, 28, 28)
        g.color = gaugeColor(percent)
        if (percent >= 0) g.draw(Arc2D.Float(2f, 2f, 28f, 28f, 90f, -3.6f * percent, Arc2D.OPEN))
        g.font = g.font.deriveFont(9f)
        g.color = foreground
        g.drawString(label, (32 - g.fontMetrics.stringWidth(label)) / 2, 19)
        g.dispose()
    }
}
