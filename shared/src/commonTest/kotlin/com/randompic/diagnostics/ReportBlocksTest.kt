package com.randompic.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The report as the screens show it before it is sent: the whole text, in blocks to scroll through. */
class ReportBlocksTest {

    private val report = BugReport(
        category = ReportCategory.VOTING,
        userDescription = "it froze\n  { \"then\" it closed",
        app = AppContext("1.0", 1, "release", "abc1234"),
        device = samplePixel,
        events = List(3) { DiagnosticEvent.RoundAdvanced(it.toLong(), it) }
    )

    @Test
    fun theBlocksTogetherAreTheWholeText() {
        val text = ReportSerializer.encode(report)
        assertEquals(text, reportBlocks(text).joinToString("\n"))
    }

    @Test
    fun eachFieldAndEachEventIsABlock() {
        val blocks = reportBlocks(ReportSerializer.encode(report))
        assertTrue(blocks.any { it.startsWith("  \"device\": {") && it.endsWith("  },") }, blocks.toString())
        assertEquals(3, blocks.count { "round_advanced" in it })
        assertEquals(1, blocks.count { "it froze" in it })
    }
}
