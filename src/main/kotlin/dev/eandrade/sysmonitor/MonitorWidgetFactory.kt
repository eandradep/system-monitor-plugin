package dev.eandrade.sysmonitor

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.content.ContentFactory
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import java.awt.geom.Arc2D
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants

class MonitorWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = "SystemMonitorGauges"
    override fun getDisplayName() = "System Monitor"
    override fun isAvailable(project: Project) = true
    override fun createWidget(project: Project): StatusBarWidget = MonitorWidget(project)
    override fun canBeEnabledOn(statusBar: StatusBar) = true
}

class MonitorToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = MonitorDashboardPanel()
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
        panel.start()
    }
}

private class MonitorWidget(private val project: Project) : CustomStatusBarWidget {
    private val panel = StatusSummaryPanel()
    private var subscription: Disposable? = null

    override fun ID() = "SystemMonitorGauges"
    override fun getComponent(): JComponent = panel

    override fun install(statusBar: StatusBar) {
        subscription = MonitorDataFeed.subscribe(panel::update)
        panel.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(event: java.awt.event.MouseEvent) {
                ToolWindowManager.getInstance(project).getToolWindow("System Monitor")?.show(null)
            }
        })
    }

    override fun dispose() {
        subscription?.dispose()
    }
}

private object MonitorDataFeed {
    private val listeners = CopyOnWriteArrayList<(MonitorSnapshot) -> Unit>()
    private var task: ScheduledFuture<*>? = null

    @Synchronized
    fun subscribe(listener: (MonitorSnapshot) -> Unit): Disposable {
        listeners.add(listener)
        if (task == null || task?.isCancelled == true) {
            task = AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay({
                val snapshot = runCatching { SystemStats.snapshot() }.getOrNull() ?: return@scheduleWithFixedDelay
                val recipients = listeners.toList()
                ApplicationManager.getApplication().invokeLater {
                    recipients.forEach { recipient ->
                        if (listeners.contains(recipient)) runCatching { recipient(snapshot) }
                    }
                }
            }, 0, 2, TimeUnit.SECONDS)
        }
        return object : Disposable {
            override fun dispose() {
                unsubscribe(listener)
            }
        }
    }

    @Synchronized
    private fun unsubscribe(listener: (MonitorSnapshot) -> Unit) {
        listeners.remove(listener)
        if (listeners.isEmpty()) {
            task?.cancel(false)
            task = null
        }
    }
}

private class StatusSummaryPanel : JComponent() {
    private var labels = listOf("CPU", "RAM")
    private var values = intArrayOf(-1, -1)
    private var currentClaudeUsage: ClaudeUsage? = null
    private var currentCodexUsage: CodexUsage? = null
    private var currentAntigravityUsage: AntigravityUsage? = null
    private var currentOllamaStatus: OllamaStatus? = null
    private var claudeInstalled = false
    private var codexInstalled = false
    private var antigravityInstalled = false
    private val codexMarkIcon = IconLoader.getIcon("/icons/openai-mark.svg", StatusSummaryPanel::class.java)
    private val codexMarkMutedIcon = IconLoader.getIcon("/icons/openai-mark-muted.svg", StatusSummaryPanel::class.java)
    private val antigravityMarkIcon = IconLoader.getIcon("/icons/antigravity-mark.svg", StatusSummaryPanel::class.java)
    private val antigravityMarkMutedIcon = IconLoader.getIcon("/icons/antigravity-mark-muted.svg", StatusSummaryPanel::class.java)
    private val ollamaMarkIcon = IconLoader.getIcon("/icons/ollama-mark.svg", StatusSummaryPanel::class.java)
    private val ollamaMarkMutedIcon = IconLoader.getIcon("/icons/ollama-mark-muted.svg", StatusSummaryPanel::class.java)
    private val receivedHistory = java.util.ArrayDeque<Long>()
    private val transmittedHistory = java.util.ArrayDeque<Long>()
    private val gaugeSize = 26
    private val gap = 7
    private val claudeWidth = 48
    private val codexWidth = 48
    private val antigravityWidth = 48
    private val ollamaWidth = 48
    private val networkGap = 8
    private val networkWidth = 58
    private val networkHeight = 20

    private fun visibleUsageIndicators(): List<UsageIndicator> = availableUsageIndicators(
        claudeInstalled, codexInstalled, antigravityInstalled, currentOllamaStatus?.installed == true,
    )

    private fun usageIndicatorBounds(): List<UsageIndicatorBounds> {
        val gaugesWidth = labels.size * gaugeSize + (labels.size - 1) * gap + 8
        val networkX = gaugesWidth + networkGap
        val providerStart = networkX + networkWidth + networkGap
        return visibleUsageIndicators().mapIndexed { index, indicator ->
            val start = providerStart + index * (claudeWidth + 2)
            UsageIndicatorBounds(indicator, start, start + claudeWidth)
        }
    }

    init {
        updatePreferredSize()
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = " "
    }

    fun update(snapshot: MonitorSnapshot) {
        val previousIndicators = visibleUsageIndicators()
        currentClaudeUsage = snapshot.claudeUsage
        currentCodexUsage = snapshot.codexUsage
        currentAntigravityUsage = snapshot.antigravityUsage
        currentOllamaStatus = snapshot.ollamaStatus
        claudeInstalled = snapshot.claudeInstalled || snapshot.claudeUsage != null
        codexInstalled = snapshot.codexInstalled || snapshot.codexUsage != null
        antigravityInstalled = snapshot.antigravityInstalled || snapshot.antigravityUsage != null
        val nextLabels = listOf("CPU", "RAM") + snapshot.gpus.indices.map { "G" + (it + 1) }
        if (nextLabels != labels) {
            labels = nextLabels
            updatePreferredSize()
            revalidate()
        }
        values = intArrayOf(snapshot.cpuPercent, snapshot.ramPercent) +
            snapshot.gpus.map { it.utilizationPercent }.toIntArray()
        if (previousIndicators != visibleUsageIndicators()) {
            updatePreferredSize()
            revalidate()
        }
        addNetworkSample(receivedHistory, snapshot.network.receivedBytesPerSecond)
        addNetworkSample(transmittedHistory, snapshot.network.transmittedBytesPerSecond)
        repaint()
    }

    override fun getToolTipText(event: MouseEvent): String? {
        return when (usageIndicatorAt(event.x, usageIndicatorBounds()) ?: return null) {
            UsageIndicator.CLAUDE -> claudeTooltip()
            UsageIndicator.CODEX -> codexTooltip()
            UsageIndicator.ANTIGRAVITY -> antigravityTooltip()
            UsageIndicator.OLLAMA -> ollamaTooltip()
        }
    }

    private fun claudeTooltip(): String = currentClaudeUsage?.sevenDay?.let {
        "Claude 7 días: queda ${it.remainingPercent}%; reinicia ${formatResetAt(it.resetsAt)}"
    } ?: "Claude: cuota semanal no disponible"

    private fun codexTooltip(): String = currentCodexUsage?.weeklyWindow?.let {
        "Codex 7 días: queda ${it.remainingPercent}%; reinicia ${formatResetAt(it.resetsAt)}"
    } ?: "Codex: cuota semanal no disponible"

    private fun antigravityTooltip(): String = currentAntigravityUsage?.weeklyBuckets.orEmpty().takeIf { it.isNotEmpty() }?.joinToString("  |  ") { bucket ->
            val remaining = bucket.remainingPercent?.let { "$it%" }
                ?: bucket.remainingAmount?.let { "$it unidades" }
                ?: "n/d"
            "Antigravity ${bucket.id}: queda $remaining; reinicia ${formatResetAt(bucket.resetsAt)}"
        } ?: "Antigravity: cuota semanal no disponible"

    private fun ollamaTooltip(): String = when (val status = currentOllamaStatus) {
        null -> "Ollama: comprobando disponibilidad"
        else -> when {
            !status.installed -> "Ollama: no instalado"
            !status.serviceAvailable -> "Ollama: servicio no disponible"
            status.models.isEmpty() -> "Ollama: sin modelos instalados"
            else -> "Ollama (${status.models.size}): ${status.models.joinToString(", ")}"
        }
    }

    private fun updatePreferredSize() {
        val gaugesWidth = labels.size * gaugeSize + (labels.size - 1) * gap + 8
        val providersWidth = visibleUsageIndicators().size * claudeWidth + (visibleUsageIndicators().size - 1).coerceAtLeast(0) * 2
        preferredSize = Dimension(
            gaugesWidth + networkGap + networkWidth + if (providersWidth > 0) networkGap + providersWidth else 0,
            gaugeSize + 4,
        )
    }

    private fun addNetworkSample(history: java.util.ArrayDeque<Long>, value: Long) {
        history.addLast(value.coerceAtLeast(0))
        while (history.size > 30) history.removeFirst()
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        val y = (height - gaugeSize) / 2f
        labels.indices.forEach { index ->
            val x = 4f + index * (gaugeSize + gap)
            val value = values[index]
            g.stroke = BasicStroke(3f)
            g.color = Color(128, 128, 128, 70)
            g.draw(Arc2D.Float(x + 2, y + 2, gaugeSize - 4f, gaugeSize - 4f, 0f, 360f, Arc2D.OPEN))
            g.color = gaugeColor(value)
            if (value >= 0) {
                g.draw(Arc2D.Float(x + 2, y + 2, gaugeSize - 4f, gaugeSize - 4f, 90f, -360f * value / 100f, Arc2D.OPEN))
            }
            g.color = foreground ?: Color.GRAY
            val text = labels[index]
            val metrics = g.fontMetrics
            g.drawString(text, x + (gaugeSize - metrics.stringWidth(text)) / 2f, y + gaugeSize / 2f + metrics.ascent / 2f - 1)
        }
        val gaugesWidth = labels.size * gaugeSize + (labels.size - 1) * gap + 8
        val indicators = visibleUsageIndicators()
        val providersWidth = indicators.size * claudeWidth + (indicators.size - 1).coerceAtLeast(0) * 2
        val networkX = gaugesWidth + networkGap.toFloat()
        val providerStart = networkX + networkWidth + if (indicators.isNotEmpty()) networkGap.toFloat() else 0f
        val separatorX = if (indicators.isNotEmpty()) networkX + networkWidth + networkGap / 2f else -1f
        g.stroke = BasicStroke(1f)
        g.color = Color(128, 128, 128, 100)
        if (separatorX >= 0) g.drawLine(separatorX.toInt(), 4, separatorX.toInt(), height - 4)
        indicators.forEachIndexed { index, indicator ->
            val x = providerStart + index * (claudeWidth + 2f)
            when (indicator) {
                UsageIndicator.CLAUDE -> drawClaudeGauge(g, x, (height - gaugeSize) / 2f)
                UsageIndicator.CODEX -> drawCodexGauge(g, x, (height - gaugeSize) / 2f)
                UsageIndicator.ANTIGRAVITY -> drawAntigravityGauge(g, x, (height - gaugeSize) / 2f)
                UsageIndicator.OLLAMA -> drawOllamaGauge(g, x, (height - gaugeSize) / 2f)
            }
        }
        if (indicators.isNotEmpty()) g.drawLine(separatorX.toInt(), 4, separatorX.toInt(), height - 4)
        drawNetworkSparkline(g, networkX, (height - networkHeight) / 2f)
        g.dispose()
    }

    private fun drawClaudeGauge(graphics: Graphics2D, x: Float, y: Float) {
        val usage = currentClaudeUsage
        val percent = usage?.gaugeUsagePercent ?: -1
        val size = 24f
        graphics.stroke = BasicStroke(2.6f)
        graphics.color = Color(128, 128, 128, 70)
        graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 0f, 360f, Arc2D.OPEN))
        if (percent >= 0) {
            graphics.color = Color(0xD9, 0x77, 0x57)
            graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 90f, -360f * percent / 100f, Arc2D.OPEN))
        }
        val cx = x + size / 2
        val cy = y + size / 2
        val color = if (percent >= 0) Color(0xD9, 0x77, 0x57) else Color.GRAY
        graphics.color = color
        graphics.stroke = BasicStroke(1.25f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        for (i in 0 until 8) {
            val angle = Math.PI * i / 4
            graphics.drawLine(
                (cx + kotlin.math.cos(angle).toFloat() * 3f).toInt(),
                (cy + kotlin.math.sin(angle).toFloat() * 3f).toInt(),
                (cx + kotlin.math.cos(angle).toFloat() * 6.5f).toInt(),
                (cy + kotlin.math.sin(angle).toFloat() * 6.5f).toInt(),
            )
        }
        graphics.fillOval((cx - 1.5f).toInt(), (cy - 1.5f).toInt(), 3, 3)
        graphics.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        graphics.color = foreground ?: Color.GRAY
        val text = if (percent >= 0) "$percent%" else "--"
        graphics.drawString(text, x + size + 3, y + size / 2 + graphics.fontMetrics.ascent / 2f - 1)
    }

    private fun drawCodexGauge(graphics: Graphics2D, x: Float, y: Float) {
        val percent = currentCodexUsage?.gaugeUsagePercent ?: -1
        val size = 24f
        val color = if (percent >= 0) Color(0x10, 0xA3, 0x7F) else Color.GRAY
        graphics.stroke = BasicStroke(2.6f)
        graphics.color = Color(128, 128, 128, 70)
        graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 0f, 360f, Arc2D.OPEN))
        if (percent >= 0) {
            graphics.color = color
            graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 90f, -360f * percent / 100f, Arc2D.OPEN))
        }
        val mark = if (percent >= 0) codexMarkIcon else codexMarkMutedIcon
        mark.paintIcon(this, graphics, (x + (size - mark.iconWidth) / 2f).toInt(), (y + (size - mark.iconHeight) / 2f).toInt())
        graphics.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        graphics.color = foreground ?: Color.GRAY
        graphics.drawString(if (percent >= 0) "$percent%" else "--", x + size + 3, y + size / 2 + graphics.fontMetrics.ascent / 2f - 1)
    }

    private fun drawAntigravityGauge(graphics: Graphics2D, x: Float, y: Float) {
        val weeklyBuckets = currentAntigravityUsage?.weeklyBuckets.orEmpty()
        val percent = currentAntigravityUsage?.gaugeUsagePercent ?: -1
        val size = 24f
        val color = if (weeklyBuckets.isNotEmpty()) Color(0x31, 0x86, 0xFF) else Color.GRAY
        graphics.stroke = BasicStroke(2.6f)
        graphics.color = Color(128, 128, 128, 70)
        graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 0f, 360f, Arc2D.OPEN))
        if (percent >= 0) {
            graphics.color = color
            graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 90f, -360f * percent / 100f, Arc2D.OPEN))
        }
        val mark = if (weeklyBuckets.isNotEmpty()) antigravityMarkIcon else antigravityMarkMutedIcon
        mark.paintIcon(this, graphics, (x + (size - mark.iconWidth) / 2f).toInt(), (y + (size - mark.iconHeight) / 2f).toInt())
        graphics.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        graphics.color = foreground ?: Color.GRAY
        graphics.drawString(if (percent >= 0) "$percent%" else "--", x + size + 3, y + size / 2 + graphics.fontMetrics.ascent / 2f - 1)
    }

    private fun drawOllamaGauge(graphics: Graphics2D, x: Float, y: Float) {
        val status = currentOllamaStatus
        val installed = status?.installed == true
        val ready = installed && status?.serviceAvailable == true
        val hasModels = ready && status?.models?.isNotEmpty() == true
        val color = when {
            hasModels -> Color(0x5B, 0x8C, 0x45)
            installed -> Color(0xD9, 0x77, 0x06)
            else -> Color(128, 128, 128)
        }
        val size = 24f
        graphics.stroke = BasicStroke(2.6f)
        graphics.color = Color(128, 128, 128, 70)
        graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 0f, 360f, Arc2D.OPEN))
        if (installed) {
            graphics.color = color
            graphics.draw(Arc2D.Float(x + 1, y + 1, size - 2, size - 2, 90f, -360f, Arc2D.OPEN))
        }
        val mark = if (hasModels) ollamaMarkIcon else ollamaMarkMutedIcon
        mark.paintIcon(this, graphics, (x + (size - mark.iconWidth) / 2f).toInt(), (y + (size - mark.iconHeight) / 2f).toInt())
        val count = when {
            status == null -> "--"
            !status.installed -> "--"
            !status.serviceAvailable -> "!"
            else -> status.models.size.toString()
        }
        graphics.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        graphics.color = foreground ?: Color.GRAY
        graphics.drawString(count, x + size + 3, y + size / 2 + graphics.fontMetrics.ascent / 2f - 1)
    }

    private fun drawNetworkSparkline(graphics: Graphics2D, x: Float, y: Float) {
        val received = receivedHistory.toList()
        val transmitted = transmittedHistory.toList()
        val maximum = (received + transmitted).maxOrNull()?.coerceAtLeast(1L) ?: 1L
        graphics.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 8)).deriveFont(8f)
        graphics.color = Color(0x29, 0x79, 0xFF)
        graphics.drawString("↓", x, y + 8f)
        graphics.color = Color(0xF5, 0x9E, 0x0B)
        graphics.drawString("↑", x, y + 18f)
        val plotX = x + 10f
        val plotWidth = networkWidth - 13f
        val plotHeight = networkHeight - 2f
        val plotY = y + 1f
        graphics.color = Color(128, 128, 128, 50)
        graphics.drawRect(plotX.toInt(), plotY.toInt(), plotWidth.toInt(), plotHeight.toInt())
        drawMiniLine(graphics, received, maximum, Color(0x29, 0x79, 0xFF), plotX, plotY, plotWidth, plotHeight)
        drawMiniLine(graphics, transmitted, maximum, Color(0xF5, 0x9E, 0x0B), plotX, plotY, plotWidth, plotHeight)
    }

    private fun drawMiniLine(
        graphics: Graphics2D,
        values: List<Long>,
        maximum: Long,
        color: Color,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
    ) {
        if (values.isEmpty()) return
        val path = java.awt.geom.Path2D.Float()
        values.forEachIndexed { index, value ->
            val sampleX = x + width * index / (values.size - 1).coerceAtLeast(1)
            val sampleY = y + height - height * value.toFloat() / maximum
            if (index == 0) path.moveTo(sampleX.toDouble(), sampleY.toDouble()) else path.lineTo(sampleX.toDouble(), sampleY.toDouble())
        }
        graphics.color = color
        graphics.stroke = BasicStroke(1.5f)
        graphics.draw(path)
    }
}

private class MonitorDashboardPanel : JPanel(BorderLayout(0, 12)), Disposable {
    private val cpuCard = GaugeCard("CPU")
    private val ramCard = GaugeCard("Memoria")
    private val networkCard = NetworkCard()
    private val gpuCards = linkedMapOf<String, GaugeCard>()
    private val gpuContainer = JPanel(FlowLayout(FlowLayout.LEFT, 12, 8))
    private val body = JPanel()
    private val gpuSection = JPanel()
    private var subscription: Disposable? = null

    init {
        border = BorderFactory.createEmptyBorder(14, 16, 16, 16)
        val heading = JLabel("Uso de recursos")
        heading.font = heading.font.deriveFont(Font.BOLD, 16f)
        add(heading, BorderLayout.NORTH)

        val metrics = JPanel(FlowLayout(FlowLayout.LEFT, 12, 8))
        metrics.add(cpuCard)
        metrics.add(ramCard)
        metrics.add(networkCard)

        gpuContainer.alignmentX = LEFT_ALIGNMENT
        val gpuHeading = JLabel("GPU")
        gpuHeading.font = gpuHeading.font.deriveFont(Font.BOLD, 13f)
        gpuSection.layout = BoxLayout(gpuSection, BoxLayout.Y_AXIS)
        gpuSection.border = BorderFactory.createEmptyBorder(14, 0, 0, 0)
        gpuSection.alignmentX = LEFT_ALIGNMENT
        gpuHeading.alignmentX = LEFT_ALIGNMENT
        gpuSection.add(gpuHeading)
        gpuSection.add(Box.createVerticalStrut(4))
        gpuSection.add(gpuContainer)
        gpuSection.isVisible = false

        body.layout = BoxLayout(body, BoxLayout.Y_AXIS)
        metrics.alignmentX = LEFT_ALIGNMENT
        body.add(metrics)
        body.add(gpuSection)
        add(body, BorderLayout.CENTER)
    }

    fun start() {
        subscription = MonitorDataFeed.subscribe(::updateSnapshot)
    }

    private fun updateSnapshot(snapshot: MonitorSnapshot) {
        cpuCard.update(snapshot.cpuPercent, "Uso total del procesador")
        ramCard.update(snapshot.ramPercent, "Memoria física en uso")
        networkCard.update(snapshot.network)

        val hasGpu = snapshot.gpus.isNotEmpty()
        if (gpuSection.isVisible != hasGpu) {
            gpuSection.isVisible = hasGpu
            body.revalidate()
            body.repaint()
        }
        val currentIds = snapshot.gpus.map { it.id }.toSet()
        if (currentIds != gpuCards.keys) {
            gpuCards.clear()
            gpuContainer.removeAll()
            snapshot.gpus.forEach { gpu ->
                val vendor = when {
                    gpu.id.startsWith("amd-") -> "AMD "
                    gpu.id.startsWith("intel-") -> "Intel "
                    else -> "NVIDIA "
                }
                val card = GaugeCard(vendor + gpu.index)
                gpuCards[gpu.id] = card
                gpuContainer.add(card)
            }
            gpuContainer.revalidate()
        }
        snapshot.gpus.forEach { gpu ->
            val memory = if (gpu.memoryUsedMiB >= 0 && gpu.memoryTotalMiB > 0) {
                String.format(Locale.ROOT, "%.1f / %.1f GiB", gpu.memoryUsedMiB / 1024.0, gpu.memoryTotalMiB / 1024.0)
            } else {
                "VRAM n/d"
            }
            gpuCards[gpu.id]?.update(gpu.utilizationPercent, gpu.name + " · " + memory)
        }
    }

    override fun dispose() {
        subscription?.dispose()
        subscription = null
    }
}

private class GaugeCard(title: String) : JPanel(BorderLayout(4, 4)) {
    private val dial = GaugeDial()
    private val details = JLabel("Esperando datos…", SwingConstants.CENTER)

    init {
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(128, 128, 128, 90)),
            BorderFactory.createEmptyBorder(8, 10, 8, 10),
        )
        preferredSize = Dimension(154, 156)
        add(JLabel(title, SwingConstants.CENTER), BorderLayout.NORTH)
        add(dial, BorderLayout.CENTER)
        details.font = details.font.deriveFont(10f)
        add(details, BorderLayout.SOUTH)
    }

    fun update(value: Int, description: String) {
        dial.value = value
        details.text = description
        repaint()
    }
}

private class NetworkCard : JPanel(BorderLayout(4, 8)) {
    private val graph = NetworkHistoryGraph()
    private val download = JLabel("↓ 0 B/s")
    private val upload = JLabel("↑ 0 B/s")

    init {
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(128, 128, 128, 90)),
            BorderFactory.createEmptyBorder(8, 12, 8, 12),
        )
        preferredSize = Dimension(260, 164)
        add(JLabel("Red", SwingConstants.CENTER), BorderLayout.NORTH)
        add(graph, BorderLayout.CENTER)
        val rates = JPanel(FlowLayout(FlowLayout.LEFT, 14, 0))
        download.foreground = Color(0x29, 0x79, 0xFF)
        upload.foreground = Color(0xF5, 0x9E, 0x0B)
        rates.add(download)
        rates.add(upload)
        add(rates, BorderLayout.SOUTH)
    }

    fun update(network: NetworkStats) {
        download.text = "↓  " + formatRate(network.receivedBytesPerSecond)
        upload.text = "↑  " + formatRate(network.transmittedBytesPerSecond)
        graph.addSample(network)
    }
}

private class NetworkHistoryGraph : JComponent() {
    private val history = java.util.ArrayDeque<NetworkStats>()

    init {
        preferredSize = Dimension(220, 92)
        minimumSize = Dimension(140, 72)
    }

    fun addSample(network: NetworkStats) {
        history.addLast(network)
        while (history.size > 30) history.removeFirst()
        repaint()
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val left = 6f
        val top = 6f
        val plotWidth = (width - 12).coerceAtLeast(1).toFloat()
        val plotHeight = (height - 12).coerceAtLeast(1).toFloat()
        g.stroke = BasicStroke(1f)
        g.color = Color(128, 128, 128, 55)
        for (line in 0..2) {
            val y = top + plotHeight * line / 2f
            g.drawLine(left.toInt(), y.toInt(), (left + plotWidth).toInt(), y.toInt())
        }
        if (history.size >= 2) {
            val samples = history.toList()
            val maximum = samples.maxOf { maxOf(it.receivedBytesPerSecond, it.transmittedBytesPerSecond) }
                .coerceAtLeast(1L)
            drawSeries(g, samples.map { it.receivedBytesPerSecond }, maximum, Color(0x29, 0x79, 0xFF), left, top, plotWidth, plotHeight)
            drawSeries(g, samples.map { it.transmittedBytesPerSecond }, maximum, Color(0xF5, 0x9E, 0x0B), left, top, plotWidth, plotHeight)
        }
        g.dispose()
    }

    private fun drawSeries(
        graphics: Graphics2D,
        values: List<Long>,
        maximum: Long,
        color: Color,
        left: Float,
        top: Float,
        plotWidth: Float,
        plotHeight: Float,
    ) {
        val path = java.awt.geom.Path2D.Float()
        values.forEachIndexed { index, value ->
            val x = left + plotWidth * index / (values.size - 1)
            val y = top + plotHeight - plotHeight * value.toFloat() / maximum
            if (index == 0) path.moveTo(x.toDouble(), y.toDouble()) else path.lineTo(x.toDouble(), y.toDouble())
        }
        graphics.color = color
        graphics.stroke = BasicStroke(2f)
        graphics.draw(path)
    }
}

private class GaugeDial : JComponent() {
    var value: Int = -1

    init {
        preferredSize = Dimension(96, 96)
        minimumSize = Dimension(72, 72)
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val diameter = minOf(width, height) - 16
        val x = (width - diameter) / 2f
        val y = (height - diameter) / 2f
        g.stroke = BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(128, 128, 128, 55)
        g.draw(Arc2D.Float(x, y, diameter.toFloat(), diameter.toFloat(), 0f, 360f, Arc2D.OPEN))
        g.color = gaugeColor(value)
        if (value >= 0) {
            g.draw(Arc2D.Float(x, y, diameter.toFloat(), diameter.toFloat(), 90f, -360f * value.coerceIn(0, 100) / 100f, Arc2D.OPEN))
        }
        g.font = (font ?: Font(Font.SANS_SERIF, Font.PLAIN, 16)).deriveFont(Font.BOLD, 16f)
        val text = formatPercent(value)
        val metrics = g.fontMetrics
        g.color = foreground ?: Color.GRAY
        g.drawString(text, (width - metrics.stringWidth(text)) / 2f, height / 2f + metrics.ascent / 3f)
        g.dispose()
    }
}

private fun gaugeColor(value: Int): Color = when {
    value < 0 -> Color.GRAY
    value < 60 -> Color(0x4C, 0xAF, 0x50)
    value < 85 -> Color(0xFF, 0xB3, 0x00)
    else -> Color(0xE5, 0x39, 0x35)
}

private fun formatResetAt(epochSeconds: Long?): String = epochSeconds?.let {
    Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.getDefault()))
} ?: "n/d"

private fun formatPercent(value: Int): String = if (value < 0) "n/d" else "$value%"

private fun formatRate(bytesPerSecond: Long): String = when {
    bytesPerSecond < 0 -> "n/d"
    bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
    bytesPerSecond < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KiB/s", bytesPerSecond / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB/s", bytesPerSecond / (1024.0 * 1024.0))
}
