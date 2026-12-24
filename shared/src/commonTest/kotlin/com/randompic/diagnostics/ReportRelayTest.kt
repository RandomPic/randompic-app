package com.randompic.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An app is built with the relay's host and key, or without: it then cannot report a bug (D4). */
class ReportRelayTest {

    @Test
    fun aHostAndAKeyGiveTheRelaysAddress() {
        val relay = ReportRelay.of(host = " reports.example.workers.dev ", key = "k3y")
        assertEquals("https://reports.example.workers.dev/report", relay?.url)
        assertEquals("k3y", relay?.key)
    }

    @Test
    fun withoutBothThereIsNoRelay() {
        assertNull(ReportRelay.of(host = null, key = null))
        assertNull(ReportRelay.of(host = "", key = ""))
        assertNull(ReportRelay.of(host = "reports.example.workers.dev", key = " "))
        assertNull(ReportRelay.of(host = "", key = "k3y"))
    }

    @Test
    fun onlyABareHostNameIsTaken() {
        // Always https, always the relay's own path: an address in full would be built wrong.
        for (host in listOf("https://reports.example.dev", "reports.example.dev/report", "reports.example.dev:8080", "me@example.dev", "a b")) {
            assertNull(ReportRelay.of(host, key = "k3y"), host)
        }
    }
}
