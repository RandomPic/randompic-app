package com.randompic.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RingBufferDiagnosticLogTest {

    private fun DiagnosticLog.rounds() = snapshot().map { (it as DiagnosticEvent.RoundAdvanced).roundNumber }

    @Test
    fun snapshotIsEmptyBeforeAnythingIsRecorded() {
        val log = RingBufferDiagnosticLog(capacity = 4) { 0L }
        assertTrue(log.snapshot().isEmpty())
    }

    @Test
    fun snapshotReturnsEventsOldestFirst() {
        val log = RingBufferDiagnosticLog(capacity = 4) { 0L }
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 1) }
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 2) }

        assertEquals(listOf(1, 2), log.rounds())
    }

    @Test
    fun oldestEventsAreEvictedOnceCapacityIsExceeded() {
        val log = RingBufferDiagnosticLog(capacity = 3) { 0L }
        repeat(5) { i -> log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = i) } }

        assertEquals(listOf(2, 3, 4), log.rounds())
    }

    @Test
    fun theDefaultCapacityIs200() {
        val log = RingBufferDiagnosticLog { 0L }
        repeat(250) { i -> log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = i) } }

        assertEquals(200, RingBufferDiagnosticLog.DEFAULT_CAPACITY)
        assertEquals((50 until 250).toList(), log.rounds())
    }

    @Test
    fun aSnapshotIsNotChangedByLaterRecords() {
        val log = RingBufferDiagnosticLog(capacity = 2) { 0L }
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 1) }
        val before = log.snapshot()
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 2) }
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 3) }

        assertEquals(1, before.size)
        assertEquals(listOf(2, 3), log.rounds())
    }

    @Test
    fun capacityMustBePositive() {
        assertFailsWith<IllegalArgumentException> { RingBufferDiagnosticLog(capacity = 0) { 0L } }
    }

    @Test
    fun theLogSuppliesTheTimestampSoCallersCannotPassWallClockTime() {
        var now = 0L
        val log = RingBufferDiagnosticLog(capacity = 4) { now }
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 1) }
        now = 5_000L
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 2) }

        assertEquals(listOf(0L, 5_000L), log.snapshot().map { it.atMs })
    }

    @Test
    fun theDefaultClockCountsFromTheLogCreationNotFromTheEpoch() {
        val log = RingBufferDiagnosticLog()
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 1) }

        // Wall-clock milliseconds would be around 1.8e12 in 2026; a monotonic offset is tiny.
        val at = log.snapshot().single().atMs
        assertTrue(at in 0L..60_000L, "atMs was $at")
    }

    @Test
    fun noOpRecordsNothing() {
        DiagnosticLog.NoOp.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = 1) }
        assertTrue(DiagnosticLog.NoOp.snapshot().isEmpty())
    }
}
