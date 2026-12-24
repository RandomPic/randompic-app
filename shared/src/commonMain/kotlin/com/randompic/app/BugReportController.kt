package com.randompic.app

import com.randompic.diagnostics.BugReport
import com.randompic.diagnostics.DeviceContextProvider
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.PendingReportStore
import com.randompic.diagnostics.ReportCategory
import com.randompic.diagnostics.ReportSerializer
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.SendResult
import com.randompic.diagnostics.SessionContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the player stands with their report (bug-reporting.md §7). */
enum class ReportStep {
    /** Choosing what they were doing and describing the problem. */
    WRITING,

    /** Reading the exact text that would leave the phone. */
    CHECKING,
    SENDING,
    SENT,

    /** The relay could not be reached: the report waits on the phone for the next launch. */
    KEPT,

    /** The relay refused it, or it could not be kept: it is gone. */
    REFUSED
}

/** Everything the report screen renders. */
data class BugReportUiState(
    val category: ReportCategory = ReportCategory.OTHER,
    val description: String = "",
    val step: ReportStep = ReportStep.WRITING,
    /** The text to be sent, from [ReportStep.CHECKING] on: what is shown is what leaves. */
    val payload: String? = null,
    /** A report kept by an earlier launch was refused by the relay, and dropped: to be said once. */
    val keptReportRefused: Boolean = false
) {
    /** Nothing to read or send without a description. */
    val canCheck: Boolean get() = description.isNotBlank()
}

/**
 * The bug report of both apps (issue #53, decision D4): the player writes it, sees the exact text,
 * then sends it. Nothing leaves the phone without that tap; [sendPending] only completes one.
 *
 * An app built without the relay's address has no controller, and shows no way to report a bug.
 *
 * Not thread-safe: [scope] runs on the main thread, like [GameController]'s.
 */
class BugReportController(
    private val sink: ReportSink,
    private val pending: PendingReportStore,
    private val device: DeviceContextProvider,
    private val log: DiagnosticLog,
    private val scope: CoroutineScope,
    /** The shape of the session that is on, or null when there is none ([toReportContext]). */
    private val session: () -> SessionContext? = { null }
) {
    private val _uiState = MutableStateFlow(BugReportUiState())
    val uiState: StateFlow<BugReportUiState> = _uiState.asStateFlow()

    /** One report at a time: a retry that ends late must not delete the report sent after it. */
    private val delivering = Mutex()

    /** The player opens the screen: their draft is still there, unless its report is gone. */
    fun open() {
        _uiState.update {
            when (it.step) {
                ReportStep.WRITING, ReportStep.SENDING -> it
                // The phone went on since that preview: the player asks for a new one.
                ReportStep.CHECKING -> it.copy(step = ReportStep.WRITING, payload = null)
                else -> BugReportUiState(keptReportRefused = it.keptReportRefused)
            }
        }
    }

    fun chooseCategory(category: ReportCategory) = whileIn(ReportStep.WRITING) { it.copy(category = category) }

    /** Text past [MAX_DESCRIPTION_LENGTH] is not taken. */
    fun describe(text: String) = whileIn(ReportStep.WRITING) { it.copy(description = text.take(MAX_DESCRIPTION_LENGTH)) }

    /** Writes the report and shows it: from here to [send], the text does not change. */
    fun check() = whileIn(ReportStep.WRITING) {
        if (!it.canCheck) return@whileIn it
        val report = BugReport(
            category = it.category,
            userDescription = it.description,
            app = device.appContext(),
            device = device.deviceContext(),
            session = session(),
            permissions = device.permissions(),
            events = log.snapshot()
        )
        it.copy(step = ReportStep.CHECKING, payload = ReportSerializer.encode(ReportSerializer.fitToLimit(report)))
    }

    fun backToWriting() = whileIn(ReportStep.CHECKING) { it.copy(step = ReportStep.WRITING, payload = null) }

    /** Sends the text on the screen. Kept first, so that it survives the app being stopped. */
    fun send() {
        val payload = _uiState.value.payload ?: return
        if (_uiState.value.step != ReportStep.CHECKING) return
        _uiState.update { it.copy(step = ReportStep.SENDING) }
        scope.launch {
            val step = delivering.withLock {
                pending.write(payload)
                when (deliver(payload)) {
                    SendResult.Sent -> ReportStep.SENT
                    SendResult.Retryable -> if (pending.read() == payload) ReportStep.KEPT else ReportStep.REFUSED
                    is SendResult.Rejected -> ReportStep.REFUSED
                }
            }
            _uiState.update { it.copy(step = step) }
        }
    }

    /**
     * At launch: sends the report the player already agreed to send, if one waits. One this version
     * of the app cannot read is dropped without a word (bug-reporting.md §4.1).
     */
    fun sendPending() {
        scope.launch {
            delivering.withLock {
                val payload = pending.read() ?: return@withLock
                if (ReportSerializer.decode(payload) == null) {
                    pending.delete()
                } else if (deliver(payload) is SendResult.Rejected) {
                    _uiState.update { it.copy(keptReportRefused = true) }
                }
            }
        }
    }

    fun dismissKeptReportRefused() = _uiState.update { it.copy(keptReportRefused = false) }

    /** Once the relay has answered for good, the report no longer waits. */
    private suspend fun deliver(payload: String): SendResult =
        sink.send(payload).also { if (it != SendResult.Retryable) pending.delete() }

    private inline fun whileIn(step: ReportStep, change: (BugReportUiState) -> BugReportUiState) =
        _uiState.update { if (it.step == step) change(it) else it }

    companion object {
        /**
         * Long enough for any description. The relay writes it twice in the issue, whose text GitHub
         * caps at 65,536 characters: with a full event log, a longer one could never be filed.
         */
        const val MAX_DESCRIPTION_LENGTH = 4_000
    }
}
