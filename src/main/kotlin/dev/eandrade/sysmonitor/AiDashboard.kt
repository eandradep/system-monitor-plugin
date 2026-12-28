package dev.eandrade.sysmonitor

import com.intellij.openapi.util.IconLoader
import java.awt.*
import java.time.Instant
import javax.swing.*
import kotlin.math.cos
import kotlin.math.sin

private data class Quota(val period: String, val remaining: Int?, val reset: Long?, val amount: Double? = null)
private data class Provider(val name: String, val mark: String, val installed: Boolean, val quotas: List<Quota>)

private fun providers(snapshot: MonitorSnapshot): List<Provider> {
    val week = tr("7 days", "7 días")
    val claude = snapshot.claudeUsage
    val codex = snapshot.codexUsage
    return listOf(
        Provider("Claude Code", "claude", snapshot.claudeInstalled, listOfNotNull(
            claude?.fiveHour?.let { Quota("5 h", it.remainingPercent, it.resetsAt) },
            claude?.sevenDay?.let { Quota(week, it.remainingPercent, it.resetsAt) },
        )),
        Provider("Codex", "openai", snapshot.codexInstalled,
            listOfNotNull(codex?.primary, codex?.secondary).mapIndexed { index, window ->
                val minutes = window.windowDurationMinutes
                val period = when {
                    minutes == null || minutes <= 0 -> tr("Limit", "Límite") + " ${index + 1}"
                    minutes == 10080L -> week
                    minutes % 60 == 0L -> "${minutes / 60} h"
                    else -> "$minutes min"
                }
                Quota(period, window.remainingPercent, window.resetsAt)
            },
        ),
        Provider("Antigravity", "antigravity", snapshot.antigravityInstalled,
            snapshot.antigravityUsage?.buckets.orEmpty().map {
                Quota(it.id, it.remainingPercent, it.resetsAt, it.remainingAmount)
            },
        ),
    )
}

internal fun resetCountdown(reset: Long?, now: Long): String {
    if (reset == null) return "—"
    val seconds = reset - now
    if (seconds <= 0) return tr("Awaiting refresh", "Pendiente de actualizar")
    if (seconds < 60) return "< 1 min"
    val minutes = seconds / 60
    return when {
        minutes >= 1440 -> "${minutes / 1440} d ${minutes / 60 % 24} h"
        minutes >= 60 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "$minutes min"
    }
}

private fun providerLabel(name: String, mark: String, active: Boolean): JLabel {
    val icon = if (mark == "claude") ClaudeMark(active) else {
        val suffix = if (active) "" else "-muted"
        IconLoader.getIcon("/icons/$mark-mark$suffix.svg", AiDashboard::class.java)
    }
    return JLabel(name, icon, JLabel.LEADING).apply {
        font = font.deriveFont(Font.BOLD)
        iconTextGap = 8
    }
}

private fun textCell(value: String) = JLabel().apply {
    putClientProperty("html.disable", true)
    text = value
    toolTipText = value
}

private fun remainingCell(quota: Quota): JComponent {
    val percent = quota.remaining ?: return textCell(
        quota.amount?.let { "$it " + tr("units", "unidades") } ?: "—",
    )
    return JPanel(BorderLayout(8, 0)).apply {
        isOpaque = false
        add(object : JComponent() {
            override fun getPreferredSize() = Dimension(88, 8)
            override fun paintComponent(graphics: Graphics) {
                val g = graphics.create() as Graphics2D
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = Color(128, 128, 128, 55)
                g.fillRoundRect(0, height / 2 - 3, width, 6, 6, 6)
                g.color = gaugeColor(100 - percent)
                g.fillRoundRect(0, height / 2 - 3, width * percent / 100, 6, 6, 6)
                g.dispose()
            }
        }, BorderLayout.CENTER)
        add(textCell("$percent%").apply {
            horizontalAlignment = SwingConstants.RIGHT
            preferredSize = Dimension(getFontMetrics(font).stringWidth("100%"), preferredSize.height)
        }, BorderLayout.EAST)
    }
}

private class UsageTable(vararg headings: String) : JPanel(GridBagLayout()) {
    private var row = 0
    private val columns = headings.size

    init {
        addRow(*headings.map {
            textCell(it).apply {
                font = font.deriveFont(Font.BOLD, font.size2D - 1)
                isOpaque = true
                background = UIManager.getColor("TableHeader.background") ?: background
                border = BorderFactory.createEmptyBorder(2, 0, 2, 0)
            }
        }.toTypedArray())
    }

    fun addRow(vararg cells: JComponent?, providerRows: Int = 1) {
        cells.forEachIndexed { index, cell ->
            if (cell == null) return@forEachIndexed
            add(cell, GridBagConstraints().apply {
                gridheight = if (index == 0) providerRows else 1
                anchor = GridBagConstraints.CENTER
                gridx = index
                gridy = row
                gridwidth = if (index == cells.lastIndex) columns - index else 1
                weightx = when (index) {
                    0 -> 0.10
                    1 -> 0.34
                    2 -> 0.22
                    3 -> 0.10
                    else -> 0.12
                }
                fill = GridBagConstraints.HORIZONTAL
                insets = Insets(3, 9, 3, 9)
            })
        }
        row++
    }

    fun separate() {
        add(JSeparator().apply { foreground = Color(128, 128, 128, 70) }, GridBagConstraints().apply {
            gridy = row++
            gridwidth = columns
            fill = GridBagConstraints.HORIZONTAL
        })
    }
}

internal class AiDashboard : JPanel(BorderLayout()) {
    private data class View(val services: List<Provider>, val local: OllamaStatus?, val minute: Long)
    private var displayed: View? = null

    init {
        add(JLabel(tr("Waiting for AI data…", "Esperando datos de IA…")), BorderLayout.NORTH)
    }

    fun updateSnapshot(snapshot: MonitorSnapshot) {
        val now = Instant.now().epochSecond
        val view = View(providers(snapshot), snapshot.ollamaStatus, now / 60)
        if (displayed == view) return
        val cloud = UsageTable(
            tr("Provider", "Proveedor"), tr("Model / window", "Modelo / período"),
            tr("Remaining", "Disponible"), tr("Used", "Usado"),
            tr("Resets in", "Se renueva en"), tr("Local time", "Hora local"),
        )
        for (service in view.services) {
            cloud.separate()
            val title = providerLabel(service.name, service.mark, service.quotas.isNotEmpty())
            if (service.quotas.isEmpty()) {
                cloud.addRow(title, textCell(if (service.installed) tr("Quota unavailable", "Cuota no disponible")
                    else tr("Not detected", "No detectado")))
            }
            service.quotas.forEachIndexed { index, quota ->
                cloud.addRow(
                    if (index == 0) title else null, textCell(quota.period), remainingCell(quota),
                    textCell(quota.remaining?.let { "${100 - it}%" } ?: "—"),
                    textCell(resetCountdown(quota.reset, now)),
                    textCell(quota.reset?.let { formatResetAt(it) } ?: "—"),
                    providerRows = service.quotas.size,
                )
            }
        }
        val content = JPanel(BorderLayout(0, 12))
        content.add(cloud, BorderLayout.NORTH)
        content.add(localTable(view.local), BorderLayout.CENTER)
        removeAll()
        add(content, BorderLayout.NORTH)
        displayed = view
        revalidate()
        repaint()
    }

    private fun localTable(status: OllamaStatus?): JPanel {
        val table = UsageTable(
            tr("Runtime", "Servicio"), tr("Local model", "Modelo local"), tr("Disk", "Disco"),
            tr("Status", "Estado"), tr("Processor", "Procesador"), tr("Context (tokens)", "Contexto (tokens)"),
        )
        table.separate()
        val title = providerLabel("Ollama", "ollama", status?.serviceAvailable == true)
        val message = when {
            status == null -> tr("Checking availability…", "Comprobando disponibilidad…")
            !status.installed -> tr("Not detected", "No detectado")
            !status.serviceAvailable -> tr("Service offline", "Servicio sin conexión")
            status.models.isEmpty() -> tr("No models installed", "Sin modelos instalados")
            else -> null
        }
        if (message != null) table.addRow(title, textCell(message))
        else status?.models?.sortedByDescending { status.details[it]?.loaded == true }?.forEachIndexed { index, model ->
            val details = status.details[model]
            val state = when (details?.loaded) {
                true -> tr("Loaded", "Cargado")
                false -> tr("Unloaded", "Sin cargar")
                null -> tr("Installed", "Instalado")
            }
            table.addRow(
                if (index == 0) title else null, textCell(model), textCell(details?.size ?: "—"),
                textCell(state), textCell(details?.processor ?: "—"), textCell(details?.context ?: "—"),
                providerRows = status.models.size,
            )
        }
        return table
    }
}

private class ClaudeMark(private val active: Boolean) : Icon {
    override fun getIconWidth() = 16
    override fun getIconHeight() = 16
    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        g.translate(x + 8, y + 8)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = if (active) Color(0xD97757) else Color.GRAY
        g.stroke = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        repeat(8) {
            val angle = Math.PI * it / 4
            g.drawLine((cos(angle) * 3).toInt(), (sin(angle) * 3).toInt(),
                (cos(angle) * 7).toInt(), (sin(angle) * 7).toInt())
        }
        g.fillOval(-1, -1, 3, 3)
        g.dispose()
    }
}
