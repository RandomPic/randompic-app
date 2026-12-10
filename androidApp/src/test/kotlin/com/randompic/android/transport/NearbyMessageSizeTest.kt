package com.randompic.android.transport

import com.google.android.gms.nearby.connection.ConnectionsClient
import com.randompic.model.FixedPointScoring
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.TimedReveal
import com.randompic.protocol.MAX_MESSAGE_BYTES
import com.randompic.protocol.NetMessage
import com.randompic.protocol.ProtocolCodec
import org.junit.Test
import kotlin.test.assertTrue

/**
 * Nearby caps a BYTES payload at [ConnectionsClient.MAX_BYTES_DATA_SIZE]. A snapshot over it is
 * refused, and the game stops syncing mid-party. Ported from the prototype's instrumented test:
 * the limit is a constant, so the JVM is enough.
 */
class NearbyMessageSizeTest {

    @Test
    fun aSnapshotOfAFullLobbyFitsInOneNearbyMessage() {
        val players = (1..8).map { Player("player-$it", "Player number $it", "endpoint-$it", it == 1) }
        val pool = (1..400).map { "media-id-$it" }
        val session = Session(
            id = "session",
            hostId = "player-1",
            mode = GameMode("Competitive", FixedPointScoring, MinimumPhotosConstraint(1), MultiRoundTournament(20), TimedReveal(30_000)),
            players = players,
            pickPool = pool,
            mediaOwners = pool.associateWith { "player-1" },
            manifestSizes = players.associate { it.id to 50 },
            playedItemIds = pool.take(200).toSet(),
            roundNumber = 200,
            scores = players.associate { it.id to 42 },
            state = SessionState.IN_ROUND
        )

        val size = ProtocolCodec.encode(NetMessage.StateSnapshot(session)).size

        assertTrue(size < ConnectionsClient.MAX_BYTES_DATA_SIZE, "snapshot is $size bytes, over Nearby's limit")
    }

    @Test
    fun theSharedMessageLimitFitsInOneNearbyMessage() {
        assertTrue(
            MAX_MESSAGE_BYTES <= ConnectionsClient.MAX_BYTES_DATA_SIZE,
            "shared/ accepts $MAX_MESSAGE_BYTES bytes, Nearby only ${ConnectionsClient.MAX_BYTES_DATA_SIZE}"
        )
    }
}
