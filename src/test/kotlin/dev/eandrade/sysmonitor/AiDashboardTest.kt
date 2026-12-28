package dev.eandrade.sysmonitor

import java.awt.Container
import javax.swing.JLabel
import javax.swing.SwingUtilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDashboardTest {
    private val empty = MonitorSnapshot(0, 0, NetworkStats(0, 0), emptyList())

    private fun Container.labels(): List<JLabel> =
        components.filterIsInstance<Container>().flatMap { if (it is JLabel) listOf(it) else it.labels() }

    private fun layoutTree(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layoutTree)
    }

    @Test
    fun centersProviderIconsAndNamesAcrossTheirRows() {
        SwingUtilities.invokeAndWait {
            val panel = AiDashboard()
            panel.updateSnapshot(empty.copy(
                claudeUsage = ClaudeUsage(ClaudeUsageWindow(10, null), ClaudeUsageWindow(20, null)),
                codexUsage = CodexUsage(CodexUsageWindow(30, null, 60), CodexUsageWindow(40, null, 120)),
                ollamaStatus = OllamaStatus(true, true, listOf("first:7b", "second:3b")),
            ))
            panel.setSize(1000, 440)
            layoutTree(panel)
            val labels = panel.labels()
            fun center(text: String): Double {
                val label = labels.single { it.text == text }
                return SwingUtilities.convertPoint(label, 0, 0, panel).y + label.height / 2.0
            }
            fun assertCentered(provider: String, first: String, last: String) {
                assertTrue(center(first) < center(last))
                assertEquals(provider, (center(first) + center(last)) / 2, center(provider), 2.0)
            }
            assertCentered("Claude Code", "5 h", tr("7 days", "7 días"))
            assertCentered("Codex", "1 h", "2 h")
            assertCentered("Ollama", "first:7b", "second:3b")
        }
    }

    @Test
    fun showsProviderIconsQuotaPeriodsResetsAndLocalModels() {
        SwingUtilities.invokeAndWait {
            val panel = AiDashboard()
            val now = java.time.Instant.now().epochSecond
            val snapshot = empty.copy(
                claudeUsage = ClaudeUsage(ClaudeUsageWindow(80, now + 4500), ClaudeUsageWindow(0, now + 186000)),
                codexUsage = CodexUsage(CodexUsageWindow(50, now + 8100, 300), CodexUsageWindow(100, now + 93000, 10080)),
                antigravityUsage = AntigravityUsage(listOf(AntigravityUsageBucket("Pro", 33, null, null))),
                ollamaStatus = OllamaStatus(true, true, listOf("qwen:7b", "local:latest"),
                    mapOf("local:latest" to OllamaModelDetails("5 GB", "100% GPU", "4096", true),
                        "qwen:7b" to OllamaModelDetails("4.7 GB", loaded = false))),
            )
            panel.updateSnapshot(snapshot)
            panel.setSize(1000, 440)
            layoutTree(panel)
            assertTrue(panel.getComponent(0).height < panel.height)
            assertTrue(panel.labels().all { it.width >= it.preferredSize.width })
            val labels = panel.labels()
            assertEquals(listOf("Claude Code", "Codex", "Antigravity", "Ollama"),
                labels.filter { it.icon != null }.map { it.text })
            assertTrue(labels.map { it.text }.containsAll(listOf(
                "5 h", "20%", "80%", formatResetAt(now + 4500), tr("7 days", "7 días"),
                "100%", "50%", "0%", "Pro", "33%", "qwen:7b", "local:latest",
                "5 GB", "100% GPU", "4096", tr("Loaded", "Cargado"),
            )))
        }
    }

    @Test
    fun distinguishesMissingCliFromUnavailableQuotaAndOfflineOrEmptyOllama() {
        SwingUtilities.invokeAndWait {
            val panel = AiDashboard()
            panel.updateSnapshot(empty.copy(codexInstalled = true, ollamaStatus = OllamaStatus(true, false, emptyList())))
            assertTrue(panel.labels().map { it.text }.containsAll(listOf(
                tr("Not detected", "No detectado"), tr("Quota unavailable", "Cuota no disponible"), tr("Service offline", "Servicio sin conexión"),
            )))
            panel.updateSnapshot(empty.copy(ollamaStatus = OllamaStatus(true, true, emptyList())))
            assertTrue(panel.labels().any { it.text == tr("No models installed", "Sin modelos instalados") })
        }
    }

    @Test
    fun handlesMissingAndExpiredResetsAndUsesEnglishFallback() {
        assertEquals("—", resetCountdown(null, 1))
        assertEquals(tr("Awaiting refresh", "Pendiente de actualizar"), resetCountdown(1, 2))
        assertEquals("< 1 min", resetCountdown(30, 1))
        assertEquals("1 h 1 min", resetCountdown(3661, 1))
        assertEquals("2 d 1 h", resetCountdown(176401, 1))
        assertEquals("Disponible", translated(java.util.Locale.forLanguageTag("es-EC"), "Remaining", "Disponible"))
        assertEquals("Remaining", translated(java.util.Locale.JAPAN, "Remaining", "Disponible"))
    }
}
