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
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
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
import javax.swing.JComponent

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
                val window = ToolWindowManager.getInstance(project).getToolWindow("System Monitor") ?: return
                val ai = panel.isAiIndicator(event.x)
                window.show {
                    (window.contentManager.selectedContent?.component as? MonitorDashboardPanel)?.selectAi(ai)
                }
            }
        })
    }

    override fun dispose() {
        subscription?.dispose()
    }
}

internal object MonitorDataFeed {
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
    private var readings: MonitorSnapshot? = null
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
        readings = snapshot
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

    fun isAiIndicator(x: Int) = usageIndicatorAt(x, usageIndicatorBounds()) != null

    override fun getToolTipText(event: MouseEvent): String? {
        val x = event.x - 4
        if (x >= 0 && x % (gaugeSize + gap) < gaugeSize) {
            val index = x / (gaugeSize + gap)
            if (index in labels.indices) return readings?.let { resourceTooltip(it, index) }
        }
        return when (usageIndicatorAt(event.x, usageIndicatorBounds()) ?: return null) {
            UsageIndicator.CLAUDE -> claudeTooltip()
            UsageIndicator.CODEX -> codexTooltip()
            UsageIndicator.ANTIGRAVITY -> antigravityTooltip()
            UsageIndicator.OLLAMA -> ollamaTooltip()
        }
    }

    private fun claudeTooltip(): String = currentClaudeUsage?.sevenDay?.let {
        quotaTooltip("Claude", "${it.remainingPercent}%", it.resetsAt)
    } ?: missingQuota("Claude")

    private fun codexTooltip(): String = currentCodexUsage?.weeklyWindow?.let {
        quotaTooltip("Codex", "${it.remainingPercent}%", it.resetsAt)
    } ?: missingQuota("Codex")

    private fun antigravityTooltip(): String = currentAntigravityUsage?.weeklyBuckets.orEmpty()
        .takeIf { it.isNotEmpty() }?.joinToString("  |  ") { bucket ->
            val remaining = bucket.remainingPercent?.let { "$it%" }
                ?: bucket.remainingAmount?.let { tr("$it units", "$it unidades") }
                ?: tr("n/a", "n/d")
            quotaTooltip("Antigravity ${bucket.id}", remaining, bucket.resetsAt)
        } ?: missingQuota("Antigravity")

    private fun missingQuota(name: String) = tr("$name · Weekly quota unavailable", "$name · Cuota semanal no disponible")

    private fun quotaTooltip(name: String, remaining: String, reset: Long?): String {
        val quota = tr("$name · 7 days · $remaining left", "$name · 7 días · $remaining disponible")
        if (reset == null) return quota
        val date = formatResetAt(reset)
        return quota + tr(" · Resets $date", " · Reinicio $date")
    }

    private fun ollamaTooltip(): String = when (val status = currentOllamaStatus) {
        null -> tr("Ollama · Checking availability", "Ollama · Comprobando disponibilidad")
        else -> when {
            !status.installed -> tr("Ollama · Not installed", "Ollama · No instalado")
            !status.serviceAvailable -> tr("Ollama · Service unavailable", "Ollama · Servicio no disponible")
            status.models.isEmpty() -> tr("Ollama · No models installed", "Ollama · Sin modelos instalados")
            else -> "Ollama (${status.models.size}) · ${status.models.joinToString(", ")}"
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

internal fun gaugeColor(value: Int): Color = when {
    value < 0 -> Color.GRAY
    value < 60 -> Color(0x4C, 0xAF, 0x50)
    value < 85 -> Color(0xFF, 0xB3, 0x00)
    else -> Color(0xE5, 0x39, 0x35)
}

internal fun formatResetAt(epochSeconds: Long?): String = epochSeconds?.let {
    val format = DateTimeFormatter.ofPattern(tr("MMM d HH:mm", "dd/MM HH:mm"), Locale.ENGLISH)
    Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(format)
} ?: tr("n/a", "n/d")

internal fun formatPercent(value: Int): String = if (value < 0) tr("n/a", "n/d") else "$value%"

internal fun formatRate(bytesPerSecond: Long): String = when {
    bytesPerSecond < 0 -> tr("n/a", "n/d")
    bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
    bytesPerSecond < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KiB/s", bytesPerSecond / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB/s", bytesPerSecond / (1024.0 * 1024.0))
}

internal fun resourceTooltip(snapshot: MonitorSnapshot, index: Int): String? {
    if (index == 1) return "RAM · ${formatPercent(snapshot.ramPercent)}"
    val gpu = snapshot.gpus.getOrNull(index - 2)
    if (index != 0 && gpu == null) return null
    val cooling = gpu?.cooling ?: snapshot.cpuCooling
    return listOfNotNull(
        gpu?.name ?: "CPU",
        formatPercent(gpu?.utilizationPercent ?: snapshot.cpuPercent),
        cooling.temperatureC?.let { String.format(Locale.ROOT, "%.1f °C", it) },
        cooling.rpm?.let { "$it RPM" } ?: cooling.fanPercent?.let { tr("Fan $it%", "Ventilador $it%") },
    ).joinToString(" · ")
}
