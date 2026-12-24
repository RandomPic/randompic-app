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
 * What the relay's HTTP [status] means for the report (bug-reporting.md §8). Only 201 says that an
 * issue was created. Any answer the relay never gives, such as the 200 or the redirect of a Wi-Fi
 * sign-in page, means that the report did not reach it: it is kept, like after a network error.
 */
fun sendResultOf(status: Int): SendResult = when (status) {
    201 -> SendResult.Sent
    429 -> SendResult.Retryable
    in 400..499 -> SendResult.Rejected(status)
    else -> SendResult.Retryable
}

/** The header that carries the app's key: a speed bump against scanners, not a secret (§8). */
const val APP_KEY_HEADER = "X-RandomPic-Key"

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
    /**
     * Sends [payload] as it is: the very text the player saw and agreed to send. Never throws for a
     * network failure, which is the usual case during a game: it returns [SendResult.Retryable].
     */
    suspend fun send(payload: String): SendResult
}
