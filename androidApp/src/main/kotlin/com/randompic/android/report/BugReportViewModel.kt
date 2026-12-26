package com.randompic.android.report

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.randompic.app.BugReportController
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.ReportRelay
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.SessionContext

/**
 * The player's bug report (issue #53), kept for the process like the game: a draft survives a
 * rotation, and a report being sent survives the screen.
 */
class BugReportViewModel(
    context: Context,
    /** Null in an app built without the relay, which offers no way to report a bug (decision D4). */
    relay: ReportRelay?,
    log: DiagnosticLog,
    session: () -> SessionContext?,
    sinkOf: (ReportRelay) -> ReportSink = { RelayReportSink(it.url, it.key) }
) : ViewModel() {

    val controller: BugReportController? = relay?.let {
        BugReportController(
            sink = sinkOf(it),
            pending = FilePendingReportStore.of(context),
            device = AndroidDeviceContextProvider(context),
            log = log,
            scope = viewModelScope,
            session = session
        )
    }

    init {
        controller?.sendPending()
    }
}
