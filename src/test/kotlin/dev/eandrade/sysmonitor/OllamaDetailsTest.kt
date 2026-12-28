package dev.eandrade.sysmonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class OllamaDetailsTest {
    private val inventory = """
        NAME             ID       SIZE      MODIFIED
        code:7b          12345    5.4 GB    2 weeks ago
        tiny:latest      23987    810 MB    yesterday
    """.trimIndent()

    @Test
    fun separatesDiskSizeFromRuntimeSizeAndReportsLoadedModels() {
        val processes = """
            NAME     ID       SIZE      PROCESSOR       CONTEXT   RUNNER   UNTIL
            code:7b  12345    6.2 GB    20/80% CPU/GPU  4096      llama    5 minutes from now
        """.trimIndent()
        val details = OllamaStatusReader.parseDetails(inventory, processes)
        assertEquals(OllamaModelDetails("5.4 GB", "20/80% CPU/GPU", "4096", true), details["code:7b"])
        assertEquals(OllamaModelDetails("810 MB", loaded = false), details["tiny:latest"])
    }

    @Test
    fun doesNotInterpretExpiryAsContextWithOlderCli() {
        val processes = "NAME ID SIZE PROCESSOR UNTIL\ncode:7b 12345 6.2 GB 100% GPU 4 minutes from now"
        assertEquals(
            OllamaModelDetails("5.4 GB", "100% GPU", loaded = true),
            OllamaStatusReader.parseDetails(inventory, processes)["code:7b"],
        )
    }

    @Test
    fun distinguishesFailedProcessLookupFromIdleService() {
        for (unavailable in listOf(null, "", "unsupported command")) {
            assertEquals(OllamaModelDetails("5.4 GB"), OllamaStatusReader.parseDetails(inventory, unavailable)["code:7b"])
        }
        val idle = OllamaStatusReader.parseDetails(inventory, "NAME ID SIZE PROCESSOR CONTEXT UNTIL\n")
        assertEquals(false, idle["code:7b"]?.loaded)
    }
}
