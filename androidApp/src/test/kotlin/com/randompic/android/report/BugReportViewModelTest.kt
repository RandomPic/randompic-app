package com.randompic.android.report

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.diagnostics.BugReport
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.ReportCategory
import com.randompic.diagnostics.ReportRelay
import com.randompic.diagnostics.ReportSerializer
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.SendResult
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What the app does about bug reports when it starts (issue #53). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class BugReportViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val store = FilePendingReportStore.of(context)
    private val sent = mutableListOf<String>()
    private val sink = object : ReportSink {
        override suspend fun send(payload: String): SendResult {
            sent += payload
            return SendResult.Sent
        }
    }

    private fun waitingReport(): String {
        val device = AndroidDeviceContextProvider(context)
        val report = BugReport(category = ReportCategory.OTHER, userDescription = "it froze", app = device.appContext(), device = device.deviceContext())
        return ReportSerializer.encode(report).also(store::write)
    }

    private fun start(relay: ReportRelay?) = BugReportViewModel(context, relay, DiagnosticLog.NoOp, session = { null }, sinkOf = { sink })

    @Test
    fun withoutARelayThereIsNothingToReportWithAndNothingLeaves() {
        waitingReport()
        assertNull(start(relay = null).controller)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun withARelayTheReportThatWaitsLeavesAtLaunch() {
        val payload = waitingReport()
        assertNotNull(start(ReportRelay.of("relay.example.com", "k3y")).controller)
        assertEquals(listOf(payload), sent)
        assertNull(store.read())
    }
}
