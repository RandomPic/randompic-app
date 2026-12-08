package com.randompic.diagnostics

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals

/** Threads are JVM-only, so this test lives in `jvmTest`. */
class RingBufferDiagnosticLogConcurrencyTest {

    @Test
    fun concurrentRecordingDoesNotLoseOrCorruptEvents() {
        val tick = AtomicLong(0)
        val log = RingBufferDiagnosticLog(capacity = 1_000) { tick.getAndIncrement() }
        val start = CountDownLatch(1)
        val threads = (0 until 8).map { t ->
            Thread {
                start.await()
                repeat(100) { i ->
                    log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = t * 100 + i) }
                }
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join() }

        val snapshot = log.snapshot()
        assertEquals(800, snapshot.size)
        assertEquals((0 until 800).toSet(), snapshot.map { (it as DiagnosticEvent.RoundAdvanced).roundNumber }.toSet())
        // A writer that loses the race takes the clock again, so the order of the buffer
        // follows the timestamps.
        val timestamps = snapshot.map { it.atMs }
        assertEquals(timestamps.sorted(), timestamps)
    }

    @Test
    fun concurrentRecordingPastCapacityKeepsExactlyCapacityEvents() {
        val tick = AtomicLong(0)
        val log = RingBufferDiagnosticLog(capacity = 50) { tick.getAndIncrement() }
        val threads = (0 until 4).map { t ->
            Thread { repeat(200) { i -> log.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = t * 200 + i) } } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        val timestamps = log.snapshot().map { it.atMs }
        assertEquals(50, timestamps.size)
        assertEquals(timestamps.sorted(), timestamps)
    }
}
