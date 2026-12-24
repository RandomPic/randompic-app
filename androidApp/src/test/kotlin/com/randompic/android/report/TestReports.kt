package com.randompic.android.report

import com.randompic.app.BugReportController
import com.randompic.diagnostics.AppContext
import com.randompic.diagnostics.DeviceContext
import com.randompic.diagnostics.DeviceContextProvider
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.PendingReportStore
import com.randompic.diagnostics.PermissionKind
import com.randompic.diagnostics.PermissionState
import com.randompic.diagnostics.Platform
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.SendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** The real controller on a made-up phone, whose reports all go to [send]. */
fun testReports(log: DiagnosticLog = DiagnosticLog.NoOp, send: suspend (String) -> SendResult = { SendResult.Sent }) = BugReportController(
    sink = object : ReportSink {
        override suspend fun send(payload: String) = send(payload)
    },
    pending = object : PendingReportStore {
        private var text: String? = null
        override fun read() = text
        override fun write(payload: String) { text = payload }
        override fun delete() { text = null }
    },
    device = object : DeviceContextProvider {
        override fun appContext() = AppContext("1.0.0", 12, "release", "abc1234")
        override fun deviceContext() = DeviceContext(Platform.ANDROID, "15", "Google", "Pixel 8", "fr-FR", 411, 914, 12_000, 35, true)
        override fun permissions() = listOf(PermissionState(PermissionKind.PHOTO_LIBRARY, granted = true))
    },
    log = log,
    scope = CoroutineScope(Dispatchers.Unconfined)
)
