package com.randompic.android.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.model.FixedPointScoring
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.TimedReveal
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The codec is tested on the JVM in `shared/` and against the protocol vectors. This repeats the
 * critical paths on ART, inside the app's own APK, where kotlinx.serialization's handling of
 * sealed hierarchies and, later, R8 rules can differ from the JVM. Ported from the prototype.
 */
@RunWith(AndroidJUnit4::class)
class ProtocolCodecOnDeviceTest {

    private fun roundTrip(message: NetMessage): NetMessage? = ProtocolCodec.decode(ProtocolCodec.encode(message))

    private val champion = GameMode(
        name = "Champion",
        scoringStrategy = FixedPointScoring,
        importConstraint = MinimumPhotosConstraint(minCount = 10),
        sessionStructure = MultiRoundTournament(totalRounds = 10),
        revealPolicy = TimedReveal(30_000)
    )

    @Test
    fun theSealedGameModeHierarchySurvives() {
        assertEquals(NetMessage.ModeChanged(champion), roundTrip(NetMessage.ModeChanged(champion)))
    }

    @Test
    fun aFullSnapshotSurvives() {
        val session = Session(
            id = "s1",
            hostId = "p1",
            mode = champion,
            players = listOf(Player("p1", "Alice", "local", isHost = true), Player("p2", "Bob", "e2", isHost = false)),
            pickPool = listOf("m1", "m2"),
            mediaOwners = mapOf("m1" to "p1", "m2" to "p2"),
            manifestSizes = mapOf("p1" to 1, "p2" to 1),
            playedItemIds = setOf("m1"),
            currentRound = Round(mediaItemId = "m1", startedAt = 1_000L, deadlineAtMs = 31_000L),
            roundNumber = 1,
            scores = mapOf("p2" to 3),
            state = SessionState.IN_ROUND
        )

        assertEquals(NetMessage.StateSnapshot(session), roundTrip(NetMessage.StateSnapshot(session)))
    }
}
