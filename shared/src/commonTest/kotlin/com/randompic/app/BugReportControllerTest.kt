package com.randompic.app

import com.randompic.diagnostics.BugReport
import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.FakeDevice
import com.randompic.diagnostics.ModeKind
import com.randompic.diagnostics.PendingReportStore
import com.randompic.diagnostics.RecordingDiagnosticLog
import com.randompic.diagnostics.ReportCategory
import com.randompic.diagnostics.ReportSerializer
import com.randompic.diagnostics.ReportSink
import com.randompic.diagnostics.Role as ReportRole
import com.randompic.diagnostics.SendResult
import com.randompic.diagnostics.SessionContext
import com.randompic.diagnostics.SessionStateKind
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** Writing, checking and sending a bug report (bug-reporting.md §7), against a fake relay. */
@OptIn(ExperimentalCoroutinesApi::class)
class BugReportControllerTest {

    /** Gives [answer], or [answers] in turn; once [open] when the test holds the relay back. */
    private class FakeRelay(var answer: SendResult = SendResult.Sent) : ReportSink {
        val received = mutableListOf<String>()
        val answers = mutableListOf<SendResult>()
        var open: CompletableDeferred<Unit>? = null
        override suspend fun send(payload: String): SendResult {
            received += payload
            val given = answers.removeFirstOrNull() ?: answer
            open?.await()
            return given
        }
    }

    private class InMemoryPending(var text: String? = null, private val full: Boolean = false) : PendingReportStore {
        override fun read() = text
        override fun write(payload: String) {
            if (!full) text = payload
        }

        override fun delete() {
            text = null
        }
    }

    private val relay = FakeRelay()
    private val pending = InMemoryPending()
    private val log = RecordingDiagnosticLog { 0L }

    private fun TestScope.controller(store: PendingReportStore = pending, session: Session? = null) = BugReportController(
        sink = relay,
        pending = store,
        device = FakeDevice(),
        log = log,
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        session = { session?.toReportContext("me") }
    )

    private fun BugReportController.write(description: String = "it froze", category: ReportCategory = ReportCategory.VOTING) {
        open()
        chooseCategory(category)
        describe(description)
    }

    private val BugReportController.step get() = uiState.value.step

    @Test
    fun aBlankDescriptionCannotBeCheckedNorSent() = runTest {
        val reports = controller()
        reports.write("  \n")
        assertFalse(reports.uiState.value.canCheck)

        reports.check()
        reports.send()

        assertEquals(ReportStep.WRITING, reports.step)
        assertNull(reports.uiState.value.payload)
        assertTrue(relay.received.isEmpty())
    }

    @Test
    fun nothingIsSentBeforeThePlayerSawIt() = runTest {
        val reports = controller()
        reports.write()

        reports.send()

        assertTrue(relay.received.isEmpty())
        assertNull(pending.text)
    }

    @Test
    fun whatIsSentIsExactlyWhatThePlayerSaw() = runTest {
        val reports = controller()
        reports.write()
        reports.check()
        val shown = assertNotNull(reports.uiState.value.payload)
        // The phone goes on recording while the player reads: that must not change the report.
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, 7) }

        reports.send()

        assertEquals(listOf(shown), relay.received)
        assertEquals(ReportStep.SENT, reports.step)
        assertNull(pending.text, "a report that was sent is not kept")
    }

    @Test
    fun theReportHoldsWhatThePlayerWroteAndWhatThePhoneKnows() = runTest {
        log.record { at -> DiagnosticEvent.RoundAdvanced(at, 3) }
        val reports = controller()
        reports.write("it froze", ReportCategory.REVEAL)
        reports.check()

        val report = assertNotNull(ReportSerializer.decode(assertNotNull(reports.uiState.value.payload)))
        assertEquals(ReportCategory.REVEAL, report.category)
        assertEquals("it froze", report.userDescription)
        assertEquals("Pixel 8", report.device.model)
        assertEquals(1, report.permissions.size)
        assertEquals(listOf<DiagnosticEvent>(DiagnosticEvent.RoundAdvanced(0, 3)), report.events)
        assertNull(report.session, "no session on, no session block")
    }

    @Test
    fun thePlayerCanGoBackAndChangeTheText() = runTest {
        val reports = controller()
        reports.write("it froze")
        reports.check()

        reports.backToWriting()
        assertEquals(ReportStep.WRITING, reports.step)
        reports.describe("it froze after the vote")
        reports.check()
        reports.send()

        assertTrue("it froze after the vote" in relay.received.single())
    }

    @Test
    fun aVeryLongTextStopsAtTheLimit() = runTest {
        val reports = controller()
        reports.write("x".repeat(BugReportController.MAX_DESCRIPTION_LENGTH + 50))
        assertEquals(BugReportController.MAX_DESCRIPTION_LENGTH, reports.uiState.value.description.length)

        reports.check()
        assertTrue(reports.uiState.value.payload!!.encodeToByteArray().size <= BugReport.MAX_BYTES)
    }

    @Test
    fun offlineTheReportIsKeptAndSentAtTheNextLaunch() = runTest {
        relay.answer = SendResult.Retryable
        val reports = controller()
        reports.write()
        reports.check()
        val shown = reports.uiState.value.payload
        reports.send()
        assertEquals(ReportStep.KEPT, reports.step)
        assertEquals(shown, pending.text)

        // The next launch, still offline, then the one after with a network.
        controller().sendPending()
        assertEquals(shown, pending.text)
        relay.answer = SendResult.Sent
        controller().sendPending()

        assertEquals(listOf(shown, shown, shown), relay.received.toList<String?>())
        assertNull(pending.text)
    }

    @Test
    fun theReportIsKeptBeforeItLeavesInCaseTheAppIsKilled() = runTest {
        relay.open = CompletableDeferred()
        val reports = controller()
        reports.write()
        reports.check()

        reports.send()

        assertEquals(ReportStep.SENDING, reports.step)
        assertEquals(reports.uiState.value.payload, pending.text)
    }

    @Test
    fun aReportThatCouldNotBeKeptIsNotPromisedForLater() = runTest {
        relay.answer = SendResult.Retryable
        val reports = controller(InMemoryPending(full = true))
        reports.write()
        reports.check()
        reports.send()

        assertEquals(ReportStep.REFUSED, reports.step)
    }

    @Test
    fun onlyTheNewestReportWaits() = runTest {
        pending.text = "an older one"
        relay.answer = SendResult.Retryable
        val reports = controller()
        reports.write()
        reports.check()
        reports.send()

        assertEquals(reports.uiState.value.payload, pending.text)
    }

    @Test
    fun aRetryUnderWayNeverDeletesTheReportSentMeanwhile() = runTest {
        val first = controller()
        first.write("first")
        first.check()
        pending.text = first.uiState.value.payload
        val network = CompletableDeferred<Unit>()
        relay.open = network
        relay.answers += listOf(SendResult.Sent, SendResult.Retryable)
        val reports = controller()
        reports.sendPending()

        reports.write("second")
        reports.check()
        reports.send()
        network.complete(Unit)

        assertEquals(listOf(true, false), relay.received.map { "first" in it })
        assertEquals(ReportStep.KEPT, reports.step)
        assertTrue("second" in assertNotNull(pending.text))
    }

    @Test
    fun aRefusedReportIsDroppedAndThePlayerKnows() = runTest {
        relay.answer = SendResult.Rejected(400)
        val reports = controller()
        reports.write()
        reports.check()
        reports.send()

        assertEquals(ReportStep.REFUSED, reports.step)
        assertNull(pending.text)
    }

    @Test
    fun aKeptReportRefusedAtLaunchIsDroppedAndThePlayerKnows() = runTest {
        val writer = controller()
        writer.write()
        writer.check()
        pending.text = writer.uiState.value.payload
        relay.answer = SendResult.Rejected(400)
        val reports = controller()

        reports.sendPending()

        assertNull(pending.text)
        assertTrue(reports.uiState.value.keptReportRefused)
        reports.dismissKeptReportRefused()
        assertFalse(reports.uiState.value.keptReportRefused)
    }

    @Test
    fun aKeptReportOfAnotherVersionIsDroppedUnsent() = runTest {
        pending.text = "{\"schemaVersion\": 999}"
        val reports = controller()

        reports.sendPending()

        assertNull(pending.text)
        assertTrue(relay.received.isEmpty())
        assertFalse(reports.uiState.value.keptReportRefused, "discarded silently (bug-reporting.md §4.1)")
    }

    @Test
    fun openingAgainKeepsADraftButStartsOverOnceTheReportIsGone() = runTest {
        val reports = controller()
        reports.write("half written")
        reports.open()
        assertEquals("half written", reports.uiState.value.description)

        reports.check()
        reports.open()
        assertEquals(ReportStep.WRITING, reports.step, "a preview left open is out of date")
        reports.check()
        reports.send()
        reports.open()

        assertEquals(BugReportUiState(), reports.uiState.value)
    }

    // --- Privacy (bug-reporting.md §5.2) --------------------------------------------------------

    private fun hostileSession(mode: GameMode = GameModePresets.Competitive) = Session(
        id = "session-antoine-party",
        hostId = "me",
        mode = mode,
        players = listOf(
            Player("me", "Marie", "EP42", isHost = true),
            Player("player-2", "Antoine", "EP43", isHost = false)
        ),
        pickPool = listOf("/storage/emulated/0/DCIM/Private/Screenshot_2026-03-14.png"),
        mediaOwners = mapOf("/storage/emulated/0/DCIM/Private/Screenshot_2026-03-14.png" to "player-2"),
        roundNumber = 2,
        state = SessionState.IN_ROUND
    )

    @Test
    fun noNameFileOrIdentifierOfTheSessionReachesTheReport() = runTest {
        val session = hostileSession(GameModePresets.Competitive.copy(name = "Antoine's house rules"))
        log.record { at -> DiagnosticEvent.PeerConnected(at, peerIndex = 0) }
        val reports = controller(session = session)
        reports.write("a photo never showed up")
        reports.check()

        val payload = assertNotNull(reports.uiState.value.payload)
        for (secret in listOf("Marie", "Antoine", "session-", "EP42", "EP43", "player-2", "\"me\"", "Screenshot", "/storage", "house rules")) {
            assertFalse(secret in payload, "a report leaked \"$secret\":\n$payload")
        }
    }

    @Test
    fun aSessionOnlyGivesItsShape() {
        val host = hostileSession().toReportContext("me")
        assertEquals(
            SessionContext(
                role = ReportRole.HOST,
                playerCount = 2,
                mode = ModeKind.COMPETITIVE,
                roundNumber = 2,
                state = SessionStateKind.IN_ROUND,
                poolSize = 1
            ),
            host
        )
        assertEquals(ReportRole.CLIENT, hostileSession().toReportContext("player-2").role)
        val custom = GameModePresets.Competitive.copy(name = "Antoine's house rules")
        assertEquals(ModeKind.UNKNOWN, hostileSession(custom).toReportContext("me").mode)
    }
}
