package com.randompic.game

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.RecordingDiagnosticLog
import com.randompic.diagnostics.SkipReason
import com.randompic.model.GameMode
import com.randompic.model.ImmediateReveal
import com.randompic.model.NoConstraint
import com.randompic.model.Player
import com.randompic.model.PointScoring
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameEngineDiagnosticsTest {

    private val host = Player("host1", "Host", "local", isHost = true)
    private val p2 = Player("p2", "Player 2", "e2", isHost = false)

    private val competitive = GameMode(
        "Competitive", PointScoring(), NoConstraint, SingleSession, ImmediateReveal
    )

    /** A lobby with two players and a pool big enough that StartSession really starts. */
    private fun readyLobby() = Session(
        id = "s1",
        hostId = host.id,
        mode = competitive,
        players = listOf(host, p2),
        pickPool = listOf("m1", "m2"),
        mediaOwners = mapOf("m1" to host.id, "m2" to p2.id),
        state = SessionState.LOBBY
    )

    private fun engine(diagnostics: DiagnosticLog) =
        GameEngine(random = Random(1), now = { 1_000L }, diagnostics = diagnostics)

    @Test
    fun anEngineBuiltWithoutALogStillConstructsAndReduces() {
        // Constructing with no DiagnosticLog must keep compiling: this is what
        // lets every existing call site and test stay untouched.
        val started = GameEngine(random = Random(1), now = { 1_000L })
            .reduce(readyLobby(), GameEvent.StartSession)
        assertEquals(SessionState.IN_ROUND, started.state)
    }

    @Test
    fun startingASessionRecordsARoundAdvancedEventCarryingOnlyTheRoundNumber() {
        val log = RecordingDiagnosticLog { 0L }
        val started = engine(log).reduce(readyLobby(), GameEvent.StartSession)

        val advanced = log.snapshot().filterIsInstance<DiagnosticEvent.RoundAdvanced>()
        assertEquals(1, advanced.size)
        assertEquals(started.roundNumber, advanced.first().roundNumber)
    }

    @Test
    fun aSubmittedVoteIsRecordedWithoutTheVotersIdentity() {
        val log = RecordingDiagnosticLog { 0L }
        val e = engine(log)
        val inRound = e.reduce(e.reduce(readyLobby(), GameEvent.StartSession), GameEvent.OpenRound)

        e.reduce(inRound, GameEvent.VoteSubmitted(p2.id, host.id, 1_000L))

        val votes = log.snapshot().filterIsInstance<DiagnosticEvent.VoteSubmitted>()
        assertEquals(1, votes.size)
        assertEquals(inRound.roundNumber, votes.first().roundNumber)
    }

    @Test
    fun aRoundSkippedForAMissingPhotoIsRecordedWithItsReason() {
        val log = RecordingDiagnosticLog { 0L }
        val e = engine(log)
        val inRound = e.reduce(readyLobby(), GameEvent.StartSession)

        e.reduce(inRound, GameEvent.MediaUnavailable(inRound.currentRound!!.mediaItemId))

        assertEquals(
            listOf(DiagnosticEvent.RoundSkipped(0L, roundNumber = 1, reason = SkipReason.PHOTO_NEVER_ARRIVED)),
            log.snapshot().filterIsInstance<DiagnosticEvent.RoundSkipped>()
        )
    }

    @Test
    fun aRoundSkippedBecauseItsOwnerLeftIsRecordedWithItsReason() {
        val log = RecordingDiagnosticLog { 0L }
        val e = engine(log)
        val inRound = e.reduce(readyLobby(), GameEvent.StartSession)
        val owner = inRound.mediaOwners.getValue(inRound.currentRound!!.mediaItemId)

        e.reduce(inRound, GameEvent.PlayerLeft(owner))

        assertEquals(
            listOf(DiagnosticEvent.RoundSkipped(0L, roundNumber = 1, reason = SkipReason.OWNER_LEFT)),
            log.snapshot().filterIsInstance<DiagnosticEvent.RoundSkipped>()
        )
    }

    @Test
    fun noOpIsTheDefaultAndRecordsNothing() {
        GameEngine(random = Random(1), now = { 1_000L })
            .reduce(readyLobby(), GameEvent.StartSession)
        assertTrue(DiagnosticLog.NoOp.snapshot().isEmpty())
    }
}
