package com.randompic.diagnostics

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
