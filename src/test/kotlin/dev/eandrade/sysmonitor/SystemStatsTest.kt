package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

class SystemStatsTest {
    @Test
    fun readsAmdUtilizationAndVramFromSysfs() {
        withTemporaryDrmRoot { root ->
            val device = root.resolve("card3/device")
            Files.createDirectories(device)
            write(device, "vendor", "0x1002\n")
            write(device, "product_name", "Radeon RX 7900 XT\n")
            write(device, "gpu_busy_percent", "42\n")
            write(device, "mem_info_vram_used", (2L * 1024 * 1024 * 1024).toString())
            write(device, "mem_info_vram_total", (20L * 1024 * 1024 * 1024).toString())

            val gpu = SystemStats.amdGpus(root).single()

            assertEquals("amd-card3", gpu.id)
            assertEquals("Radeon RX 7900 XT", gpu.name)
            assertEquals(42, gpu.utilizationPercent)
            assertEquals(2048L, gpu.memoryUsedMiB)
            assertEquals(20480L, gpu.memoryTotalMiB)
        }
    }

    @Test
    fun ignoresNonAmdDisplayDevicesAndToleratesMissingMetrics() {
        withTemporaryDrmRoot { root ->
            val intel = root.resolve("card0/device")
            Files.createDirectories(intel)
            write(intel, "vendor", "0x8086")

            val amd = root.resolve("card2/device")
            Files.createDirectories(amd)
            write(amd, "vendor", "0x1002")
            write(amd, "product_name", "Radeon RX 6400")

            val integrated = root.resolve("card4/device")
            Files.createDirectories(integrated)
            write(integrated, "vendor", "0x1002")
            write(integrated, "product_name", "AMD Radeon Graphics")
            write(integrated, "mem_info_vram_total", (512L * 1024 * 1024).toString())

            val integratedVega = root.resolve("card5/device")
            Files.createDirectories(integratedVega)
            write(integratedVega, "vendor", "0x1002")
            write(integratedVega, "product_name", "Radeon RX Vega 11 Graphics")
            write(integratedVega, "mem_info_vram_total", (4L * 1024 * 1024 * 1024).toString())

            val gpus = SystemStats.amdGpus(root)

            assertEquals(3, gpus.size)
            val discrete = gpus.single { it.id == "amd-card2" }
            assertEquals("Radeon RX 6400", discrete.name)
            assertEquals(-1, discrete.utilizationPercent)
            assertEquals(-1L, discrete.memoryUsedMiB)
            assertTrue(gpus.any { it.name == "AMD Radeon Graphics" })
            assertTrue(gpus.any { it.name == "Radeon RX Vega 11 Graphics" })
        }
    }

    @Test
    fun includesAmdDevicesWithoutProductName() {
        withTemporaryDrmRoot { root ->
            val device = root.resolve("card1/device")
            Files.createDirectories(device)
            write(device, "vendor", "0x1002")
            write(device, "mem_info_vram_total", (4L * 1024 * 1024 * 1024).toString())

            assertEquals(1, SystemStats.amdGpus(root).size)
        }
    }

    @Test
    fun parsesIntelGpuTopBusyValues() {
        val output = """[
            { "engines": { "Render/3D": { "busy": 13.5 }, "Video": { "busy": 5.0 } } },
            { "engines": { "Render/3D": { "busy": 71.8 }, "Video": { "busy": 0.0 } } }
        ]"""

        assertEquals(71, SystemStats.parseIntelGpuUtilization(output))
    }

    @Test
    fun parsesOllamaModelNamesFromListOutput() {
        val output = """NAME                                ID              SIZE      MODIFIED
qwen2.5-coder:7b-instruct-q5_K_M    776a38ef72ba    5.4 GB    3 days ago
llama3.2:latest                    abcd1234        2.0 GB    1 day ago
"""

        assertEquals(
            listOf("qwen2.5-coder:7b-instruct-q5_K_M", "llama3.2:latest"),
            SystemStats.parseOllamaModels(output),
        )
        assertTrue(SystemStats.parseOllamaModels("NAME ID SIZE MODIFIED\n").isEmpty())
    }

    @Test
    fun parsesClaudeRemainingQuotaAndResetTimesForBothWindows() {
        val usage = SystemStats.parseClaudeUsage(
            """{"rate_limits":{"five_hour":{"used_percentage":35,"resets_at":"2026-12-02T18:00:00Z"},"seven_day":{"used_percentage":72,"resets_at":1796848800}}}""",
        )

        assertEquals(65, usage?.fiveHour?.remainingPercent)
        assertEquals(1796234400L, usage?.fiveHour?.resetsAt)
        assertEquals(28, usage?.sevenDay?.remainingPercent)
        assertEquals(1796848800L, usage?.sevenDay?.resetsAt)
    }

    @Test
    fun parsesCodexPrimaryAndSecondaryRateLimitWindows() {
        val response = """{"result":{"rateLimitsByLimitId":{"codex":{"primary":{"usedPercent":34,"windowDurationMins":300,"resetsAt":1796239000},"secondary":{"usedPercent":12,"windowDurationMins":10080,"resetsAt":1796843800}}}}}"""

        val usage = SystemStats.parseCodexUsage(response)

        assertEquals(34, usage?.primary?.usedPercent)
        assertEquals(66, usage?.primary?.remainingPercent)
        assertEquals(300L, usage?.primary?.windowDurationMinutes)
        assertEquals(1796239000L, usage?.primary?.resetsAt)
        assertEquals(12, usage?.secondary?.usedPercent)
        assertEquals(10080L, usage?.secondary?.windowDurationMinutes)
    }

    @Test
    fun parsesLegacyCodexRateLimitsAndIgnoresUnavailableWindows() {
        val response = """{"result":{"rateLimits":{"primary":{"usedPercent":100,"windowDurationMins":null,"resetsAt":null}}}}"""

        val usage = SystemStats.parseCodexUsage(response)

        assertEquals(100, usage?.primary?.usedPercent)
        assertEquals(null, usage?.primary?.windowDurationMinutes)
        assertEquals(null, usage?.primary?.resetsAt)
        assertEquals(null, usage?.secondary)
        assertEquals(null, SystemStats.parseCodexUsage("{}"))
        assertEquals(null, SystemStats.parseCodexUsage("not json"))
    }

    @Test
    fun selectsCodexWeeklyWindowForTooltip() {
        val usage = SystemStats.parseCodexUsage(
            """{"result":{"rateLimits":{"primary":{"usedPercent":30,"windowDurationMins":300},"secondary":{"usedPercent":15,"windowDurationMins":10080}}}}""",
        )

        assertEquals(15, usage?.weeklyWindow?.usedPercent)
        assertEquals(85, usage?.weeklyWindow?.remainingPercent)
        assertEquals(30, usage?.dailyWindow?.usedPercent)
        assertEquals(30, usage?.gaugeUsagePercent)
    }

    @Test
    fun doesNotTreatDailyCodexWindowAsWeekly() {
        val usage = SystemStats.parseCodexUsage(
            """{"result":{"rateLimits":{"primary":{"usedPercent":30,"windowDurationMins":300},"secondary":{"usedPercent":15,"windowDurationMins":1440}}}}""",
        )

        assertEquals(null, usage?.weeklyWindow)
        assertEquals(30, usage?.dailyWindow?.usedPercent)
    }

    @Test
    fun selectsAntigravityDailyBucketForUsageGauge() {
        val usage = AntigravityUsage(
            listOf(
                AntigravityUsageBucket("model-daily", 72, null, null),
                AntigravityUsageBucket("model-weekly", 84, null, null),
            ),
        )

        assertEquals(listOf("model-daily"), usage.dailyBuckets.map { it.id })
        assertEquals(listOf("model-weekly"), usage.weeklyBuckets.map { it.id })
        assertEquals(28, usage.gaugeUsagePercent)
        assertEquals(16, AntigravityUsage(listOf(AntigravityUsageBucket("model-weekly", 84, null, null))).gaugeUsagePercent)
    }

    @Test
    fun fallsBackToClaudeWeeklyUsageWhenShortWindowIsMissing() {
        val usage = ClaudeUsage(fiveHour = null, sevenDay = ClaudeUsageWindow(usedPercent = 41, resetsAt = null))

        assertEquals(41, usage.gaugeUsagePercent)
    }

    @Test
    fun parsesAntigravityQuotaAndResetTimeWithoutAccountMetadata() {
        val usage = SystemStats.parseAntigravityUsage(
            """{"quota":{"gemini-weekly":{"remaining_fraction":0.9378,"reset_time":"2026-12-07T07:50:32Z"},"disabled":{"remaining_fraction":0.2,"disabled":true}}}""",
        )

        assertEquals(1, usage?.buckets?.size)
        assertEquals("gemini-weekly", usage?.buckets?.single()?.id)
        assertEquals(93, usage?.buckets?.single()?.remainingPercent)
        assertEquals(1796629832L, usage?.buckets?.single()?.resetsAt)
        assertEquals(null, SystemStats.parseAntigravityUsage("{}"))
    }

    @Test
    fun parsesAntigravityCliUsageReportForIdleRefresh() {
        val usage = SystemStats.parseAntigravityUsageReport(
            "Gemini Models\tWeekly Limit Remaining\t84%\t2026-12-09T20:19:18Z",
        )

        assertEquals(1, usage?.buckets?.size)
        assertEquals("Gemini Models · Weekly Limit Remaining", usage?.buckets?.single()?.id)
        assertEquals(84, usage?.buckets?.single()?.remainingPercent)
        assertEquals(1796847558L, usage?.buckets?.single()?.resetsAt)
        assertEquals(1, usage?.weeklyBuckets?.size)
        assertEquals(null, SystemStats.parseAntigravityUsageReport("no quota data"))
    }

    @Test
    fun routesTooltipsOnlyToEachProvidersIndicator() {
        val bounds = listOf(
            UsageIndicatorBounds(UsageIndicator.CLAUDE, 100, 148),
            UsageIndicatorBounds(UsageIndicator.CODEX, 150, 198),
            UsageIndicatorBounds(UsageIndicator.ANTIGRAVITY, 200, 248),
            UsageIndicatorBounds(UsageIndicator.OLLAMA, 250, 298),
        )

        assertEquals(null, usageIndicatorAt(99, bounds))
        assertEquals(UsageIndicator.CLAUDE, usageIndicatorAt(100, bounds))
        assertEquals(UsageIndicator.CODEX, usageIndicatorAt(197, bounds))
        assertEquals(UsageIndicator.ANTIGRAVITY, usageIndicatorAt(200, bounds))
        assertEquals(UsageIndicator.OLLAMA, usageIndicatorAt(297, bounds))
        assertEquals(null, usageIndicatorAt(298, bounds))
    }

    @Test
    fun showsInstalledAiIndicatorsEvenWithoutQuotaData() {
        assertEquals(
            listOf(UsageIndicator.CLAUDE, UsageIndicator.ANTIGRAVITY),
            availableUsageIndicators(claudeInstalled = true, codexInstalled = false, antigravityInstalled = true, ollamaInstalled = false),
        )
        assertEquals(
            listOf(UsageIndicator.OLLAMA),
            availableUsageIndicators(claudeInstalled = false, codexInstalled = false, antigravityInstalled = false, ollamaInstalled = true),
        )
    }

    @Test
    fun selectsPlatformSpecificMetricsAndKeepsUnsupportedSourcesUnavailable() {
        val linux = LinuxMetricsProvider({ 42 }, { NetworkStats(10, 20) }, { emptyList() })
        val portable = PortableMetricsProvider { 37 }
        val native = NativeMetricsProvider({ 50 }, { NetworkStats(30, 40) }, { emptyList() })

        assertEquals(42, platformMetricsProvider("Linux", linux, portable).ramPercent())
        assertEquals(NetworkStats(10, 20), platformMetricsProvider("Linux", linux, portable).network())
        assertEquals(37, platformMetricsProvider("Mac OS X", linux, portable).ramPercent())
        assertEquals(NetworkStats(-1, -1), platformMetricsProvider("Mac OS X", linux, portable).network())
        assertEquals(NetworkStats(-1, -1), platformMetricsProvider("Windows 11", linux, portable).network())
        assertEquals(50, platformMetricsProvider("Windows 11", linux, portable, native, native).ramPercent())
        assertEquals(NetworkStats(30, 40), platformMetricsProvider("Mac OS X", linux, portable, native, native).network())
        assertEquals(37, platformMetricsProvider("FreeBSD", linux, portable, native, native).ramPercent())
    }

    @Test
    fun parsesWindowsNetworkAdapterCountersFromJson() {
        val counters = SystemStats.parseWindowsNetworkCounters(
            """[{"Name":"Ethernet","ReceivedBytes":1024,"SentBytes":2048},{"Name":"Wi-Fi","ReceivedBytes":512,"SentBytes":256}]""",
        )

        assertEquals(2, counters.size)
        assertEquals(1024L, counters["Ethernet"]?.received)
        assertEquals(2048L, counters["Ethernet"]?.transmitted)
        assertTrue(SystemStats.parseWindowsNetworkCounters("not json").isEmpty())
    }

    @Test
    fun parsesMacosNetstatByteCountersAndSkipsLoopback() {
        val counters = SystemStats.parseMacosNetworkCounters(
            """Name Mtu Network Address Ipkts Ierrs Ibytes Opkts Oerrs Obytes Colls
en0 1500 <Link#1> aa 10 0 4096 8 0 2048 0
lo0 16384 <Link#2> bb 10 0 100 10 0 100 0
""",
        )

        assertEquals(1, counters.size)
        assertEquals(4096L, counters["en0"]?.received)
        assertEquals(2048L, counters["en0"]?.transmitted)
    }

    @Test
    fun returnsNoAmdCardsWhenDrmSysfsRootIsAbsent() {
        withTemporaryDrmRoot { root ->
            val missingRoot = root.resolve("missing")

            assertTrue(SystemStats.amdGpus(missingRoot).isEmpty())
        }
    }

    private fun withTemporaryDrmRoot(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("amd-drm-fixture")
        try {
            block(root)
        } finally {
            Files.walk(root).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun write(directory: Path, name: String, value: String) {
        Files.writeString(directory.resolve(name), value)
    }
}
