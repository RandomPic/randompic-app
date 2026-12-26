package com.randompic.app

import com.randompic.diagnostics.DeviceContextProvider
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.PendingReportStore
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.RingBufferDiagnosticLog
import com.randompic.diagnostics.SendResult
import com.randompic.diagnostics.sendResultOf
import com.randompic.transport.tcp.Stoppable
import kotlin.coroutines.resume
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

// What the iOS app needs to run the shared BugReportController (issue #53, ADR 0016).

/**
 * Sends a report as the app does, with URLSession. Swift cannot implement a Kotlin `suspend`
 * function, hence this callback: call [onAnswer] once, from any thread, with the relay's HTTP
 * status, or with null when no answer came. What a status means is decided here, as on Android.
 */
interface SwiftReportSink {
    fun send(payload: String, onAnswer: (Int?) -> Unit)
}

private class CallbackReportSink(private val swift: SwiftReportSink) : ReportSink {
    override suspend fun send(payload: String): SendResult {
        val status = suspendCancellableCoroutine { call ->
            swift.send(payload) { if (call.isActive) call.resume(it) }
        }
        return if (status == null) SendResult.Retryable else sendResultOf(status)
    }
}

/** The app's bug report, on the main thread, for the whole life of the app. */
fun iosBugReportController(
    sink: SwiftReportSink,
    pending: PendingReportStore,
    device: DeviceContextProvider,
    log: DiagnosticLog,
    game: GameController,
    /** This phone's player in [game]'s sessions; it never goes in the report. */
    localPlayerId: String
): BugReportController = BugReportController(
    sink = CallbackReportSink(sink),
    pending = pending,
    device = device,
    log = log,
    scope = MainScope(),
    session = { game.uiState.value.session?.toReportContext(localPlayerId) }
)

/** What a bug report tells of the games of this launch, in memory only. */
fun iosDiagnosticLog(): DiagnosticLog = RingBufferDiagnosticLog()

/** The state the screen shows now; `uiState.value` reaches Swift untyped. */
val BugReportController.currentUiState: BugReportUiState get() = uiState.value

/** What the player wrote; `description` reaches Swift under another name, NSObject having its own. */
val BugReportUiState.writtenText: String get() = description

/** Calls [onChange] on the main thread with each state, the current one first, until stopped. */
fun BugReportController.watchUiState(onChange: (BugReportUiState) -> Unit): Stoppable {
    val scope = MainScope()
    scope.launch { uiState.collect { onChange(it) } }
    return Stoppable { scope.cancel() }
}
