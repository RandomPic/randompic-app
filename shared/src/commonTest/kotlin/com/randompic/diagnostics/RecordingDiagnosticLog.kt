package com.randompic.diagnostics

/**
 * Test double that keeps every recorded event, oldest first, stamped by [elapsedMs].
 *
 * Stands in for the production ring buffer until it is ported to `shared/`; tests here only
 * need to see what was recorded, not the bounded, thread-safe buffering.
 */
class RecordingDiagnosticLog(
    private val elapsedMs: () -> Long
) : DiagnosticLog {

    private val events = mutableListOf<DiagnosticEvent>()

    override fun record(event: (atMs: Long) -> DiagnosticEvent) {
        events += event(elapsedMs())
    }

    override fun snapshot(): List<DiagnosticEvent> = events.toList()
}
