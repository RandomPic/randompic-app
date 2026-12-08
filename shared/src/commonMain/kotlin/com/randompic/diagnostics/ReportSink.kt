package com.randompic.diagnostics

sealed interface SendResult {
    /** The report reached the relay and an issue was created. */
    data object Sent : SendResult

    /** No connectivity, or the relay is rate-limiting or temporarily down. Keep and retry. */
    data object Retryable : SendResult

    /** The relay refused the report. Discard it; retrying will not help. */
    data class Rejected(val statusCode: Int) : SendResult
}

/**
 * Where a finished report is delivered.
 *
 * Only the interface lives in `shared/`: `shared/` never sends anything off the device (decision
 * D4). Each app implements it in a file whose name contains `ReportSink`, which makes that code a
 * sensitive path. The composer depends on this interface rather than on the relay, so a different
 * delivery (a share-sheet fallback, another endpoint) can be added without touching the UI or the
 * report model.
 */
interface ReportSink {
    suspend fun send(report: BugReport): SendResult
}
