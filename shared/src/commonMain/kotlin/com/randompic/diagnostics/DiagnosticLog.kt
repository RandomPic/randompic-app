package com.randompic.diagnostics

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.TimeSource

/**
 * Records diagnostic events for a possible bug report.
 *
 * [record] takes a factory rather than an event so that the log, not the call
 * site, supplies the timestamp. No caller can pass a wall-clock time even by
 * accident.
 *
 * Implementations must be safe to call from any thread: the transport, the
 * media pipeline and the UI all record into the same instance.
 */
interface DiagnosticLog {

    fun record(event: (atMs: Long) -> DiagnosticEvent)

    /** The buffered events, oldest first. */
    fun snapshot(): List<DiagnosticEvent>

    /**
     * The default for every injected DiagnosticLog parameter, so that adding
     * instrumentation to a module leaves its existing call sites and tests
     * untouched.
     */
    object NoOp : DiagnosticLog {
        override fun record(event: (atMs: Long) -> DiagnosticEvent) = Unit
        override fun snapshot(): List<DiagnosticEvent> = emptyList()
    }
}

/**
 * Holds the most recent [capacity] events for the lifetime of the process.
 *
 * Deliberately not cleared when a session ends: players normally report a bug after the game has
 * finished, and clearing on session end would leave exactly those reports empty.
 *
 * [elapsedMs] must be a monotonic clock, never wall-clock time. The default measures from the
 * creation of this log with [TimeSource.Monotonic].
 *
 * Thread safety without `synchronized`, which common code does not have: the buffer is an
 * immutable list swapped by compare-and-set. A writer that loses the race takes the clock and
 * calls its factory again, so the events stay ordered by [DiagnosticEvent.atMs]. The factory may
 * therefore run more than once for one recorded event; it must only build the event.
 */
@OptIn(ExperimentalAtomicApi::class)
class RingBufferDiagnosticLog(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val elapsedMs: () -> Long = monotonicElapsedMs()
) : DiagnosticLog {

    init {
        require(capacity > 0) { "capacity must be positive, was $capacity" }
    }

    private val buffer = AtomicReference<List<DiagnosticEvent>>(emptyList())

    override fun record(event: (atMs: Long) -> DiagnosticEvent) {
        while (true) {
            val current = buffer.load()
            val recorded = event(elapsedMs())
            val next = if (current.size == capacity) current.drop(1) + recorded else current + recorded
            if (buffer.compareAndSet(current, next)) return
        }
    }

    override fun snapshot(): List<DiagnosticEvent> = buffer.load()

    companion object {
        const val DEFAULT_CAPACITY = 200

        /** Monotonic milliseconds since the call. Never wall-clock. */
        fun monotonicElapsedMs(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}
