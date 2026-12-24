package com.randompic.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals

/** What each answer of the relay means for a report (bug-reporting.md §7 and §8). */
class ReportSinkTest {

    @Test
    fun onlyCreatedMeansSent() {
        assertEquals(SendResult.Sent, sendResultOf(201))
    }

    @Test
    fun aBusyOrBrokenRelayIsTriedAgainLater() {
        // 429 rate-limited, 500 relay not configured, 502 GitHub down, 503 intake disabled.
        for (status in listOf(429, 500, 502, 503)) assertEquals(SendResult.Retryable, sendResultOf(status), "status $status")
    }

    @Test
    fun aRefusedReportIsNotTriedAgain() {
        for (status in listOf(400, 401, 404, 413)) assertEquals(SendResult.Rejected(status), sendResultOf(status), "status $status")
    }

    @Test
    fun anAnswerThatIsNotTheRelaysIsTriedAgainLater() {
        // A Wi-Fi sign-in page answers 200 or redirects: the report never reached the relay.
        for (status in listOf(200, 204, 302, 307)) assertEquals(SendResult.Retryable, sendResultOf(status), "status $status")
    }
}
