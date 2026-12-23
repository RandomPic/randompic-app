package com.randompic.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportSerializerTest {

    private fun report(
        events: List<DiagnosticEvent> = emptyList(),
        description: String = "the photo never appeared"
    ) = BugReport(
        category = ReportCategory.HOSTING,
        userDescription = description,
        app = AppContext("1.0", 1, "release", "abc1234"),
        device = samplePixel,
        session = SessionContext(Role.HOST, 4, ModeKind.COMPETITIVE, 3, SessionStateKind.IN_ROUND, 40),
        permissions = listOf(PermissionState(PermissionKind.BLUETOOTH_SCAN, granted = true)),
        events = events
    )

    private fun utf8Size(report: BugReport) = ReportSerializer.encode(report).encodeToByteArray().size

    @Test
    fun aReportRoundTripsThroughJson() {
        val original = report(
            events = listOf(
                DiagnosticEvent.RoundAdvanced(10, 3),
                DiagnosticEvent.PeerDisconnected(12, peerIndex = 2, reason = DisconnectReason.TIMEOUT),
                DiagnosticEvent.PermissionResult(15, PermissionKind.MEDIA_PICKER, granted = false)
            )
        ).copy(crash = CrashInfo("java.io.IOException", listOf("a.b.C.d(C.kt:1)")))
        val decoded = ReportSerializer.decode(ReportSerializer.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun eventsAreTaggedWithTheirStableSerialName() {
        val json = ReportSerializer.encode(report(events = listOf(DiagnosticEvent.RoundAdvanced(10, 3))))
        assertTrue("\"type\": \"round_advanced\"" in json, json)
    }

    /** The player reads the report before sending it: one fact per line (bug-reporting.md §7). */
    @Test
    fun aReportIsWrittenForThePlayerToRead() {
        val lines = ReportSerializer.encode(report()).lines()
        assertTrue("  \"userDescription\": \"the photo never appeared\"," in lines, lines.joinToString("\n"))
        assertTrue("    \"model\": \"Pixel 8\"," in lines, lines.joinToString("\n"))
    }

    @Test
    fun anIphoneReportHasNoAndroidField() {
        val original = report().copy(device = sampleIphone, session = null)
        val json = ReportSerializer.encode(original)
        assertTrue("\"platform\": \"IOS\"" in json, json)
        for (absent in listOf("apiLevel", "playServicesAvailable", "session", "crash", "null")) {
            assertTrue(absent !in json, "$absent in $json")
        }
        assertEquals(original, ReportSerializer.decode(json))
    }

    @Test
    fun decodeReturnsNullForMalformedJsonInsteadOfThrowing() {
        assertNull(ReportSerializer.decode("{ this is not json"))
    }

    @Test
    fun decodeReturnsNullForAnUnknownEventType() {
        val json = ReportSerializer.encode(report(events = listOf(DiagnosticEvent.RoundAdvanced(10, 3))))
            .replace("round_advanced", "renamed_since")
        assertNull(ReportSerializer.decode(json))
    }

    @Test
    fun decodeReturnsNullWhenTheSchemaVersionDoesNotMatch() {
        val json = ReportSerializer.encode(report()).replace(
            "\"schemaVersion\": ${BugReport.SCHEMA_VERSION}",
            "\"schemaVersion\": 999"
        )
        assertNull(ReportSerializer.decode(json))
    }

    @Test
    fun decodeToleratesUnknownFieldsWrittenByANewerAppVersion() {
        val json = ReportSerializer.encode(report())
            .replaceFirst("{", "{\"somethingNew\":42,")
        assertEquals(report(), ReportSerializer.decode(json))
    }

    @Test
    fun fitToLimitDropsTheOldestEventsFirst() {
        val many = (0 until 200).map { DiagnosticEvent.RoundAdvanced(it.toLong(), it) }
        val fitted = ReportSerializer.fitToLimit(report(events = many), maxBytes = 2_000)

        assertTrue(utf8Size(fitted) <= 2_000)
        assertTrue(fitted.events.isNotEmpty(), "expected some events to survive")
        assertEquals(
            199,
            (fitted.events.last() as DiagnosticEvent.RoundAdvanced).roundNumber,
            "the newest event must be kept"
        )
    }

    @Test
    fun fitToLimitTruncatesTheDescriptionWhenDroppingEveryEventIsNotEnough() {
        val fitted = ReportSerializer.fitToLimit(report(description = "x".repeat(10_000)), maxBytes = 1_200)

        assertTrue(utf8Size(fitted) <= 1_200)
        assertTrue(fitted.events.isEmpty())
        assertTrue(fitted.userDescription.endsWith(ReportSerializer.TRUNCATION_MARKER))
    }

    @Test
    fun fitToLimitCountsUtf8BytesNotCharacters() {
        // "é" is one character but two UTF-8 bytes: a character count would overshoot the limit.
        val fitted = ReportSerializer.fitToLimit(report(description = "é".repeat(5_000)), maxBytes = 1_200)

        assertTrue(utf8Size(fitted) <= 1_200, "size was ${utf8Size(fitted)}")
        assertTrue(fitted.userDescription.endsWith(ReportSerializer.TRUNCATION_MARKER))
    }

    @Test
    fun fitToLimitLeavesASmallReportUntouched() {
        val small = report(events = listOf(DiagnosticEvent.RoundAdvanced(1, 1)))
        assertEquals(small, ReportSerializer.fitToLimit(small))
    }

    @Test
    fun aFullLogFitsUnderTheDefaultLimit() {
        val log = RingBufferDiagnosticLog { 1_000_000L }
        repeat(RingBufferDiagnosticLog.DEFAULT_CAPACITY) { i ->
            log.record { at -> DiagnosticEvent.MediaTransferCompleted(at, peerIndex = i % 8, sizeBytes = 4_000_000L, durationMs = 1_500L) }
        }
        val full = report(events = log.snapshot())
        assertTrue(utf8Size(full) <= BugReport.MAX_BYTES, "size was ${utf8Size(full)}")
        assertEquals(full, ReportSerializer.fitToLimit(full))
    }
}
