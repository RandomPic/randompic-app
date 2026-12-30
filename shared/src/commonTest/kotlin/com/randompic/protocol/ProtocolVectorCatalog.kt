package com.randompic.protocol

import com.randompic.model.GameMode
import com.randompic.model.ImmediateReveal
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoConstraint
import com.randompic.model.NoScoring
import com.randompic.model.PointScoring
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.model.SpeedBonus
import com.randompic.model.TimedReveal
import com.randompic.model.Vote

/** A message whose exact encoding is pinned in `protocol/vectors/<name>.json`. */
data class ProtocolVector(val name: String, val description: String, val message: NetMessage)

/**
 * Kotlin side of `protocol/vectors/`: one entry per file. The values are written out literally,
 * not taken from the presets, so that changing a preset never changes a vector.
 */
object ProtocolVectorCatalog {

    private val alice = Player("p1", "Alice", "local", isHost = true)
    private val bob = Player("p2", "Bob", "endpoint-2", isHost = false)
    private val chloe = Player("p3", "Chloé", "endpoint-3", isHost = false)

    val all: List<ProtocolVector> = listOf(
        ProtocolVector(
            "hello",
            "First message on any connection, here from the host.",
            NetMessage.Hello(playerId = "p1", displayName = "Alice", isHost = true)
        ),
        ProtocolVector(
            "hello_escaped_name",
            "Non-ASCII text, quotes, a backslash and a newline: UTF-8 bytes and JSON escapes are pinned.",
            NetMessage.Hello(playerId = "p2", displayName = "Zoé \"Z\" \\ 🎉\n", isHost = false)
        ),
        ProtocolVector(
            "manifest",
            "Client to host: the media ids this player contributes.",
            NetMessage.Manifest(mediaIds = listOf("m3", "m4", "m5"))
        ),
        ProtocolVector(
            "manifest_empty",
            "An empty manifest stays an empty list, never [\"\"].",
            NetMessage.Manifest(mediaIds = emptyList())
        ),
        ProtocolVector(
            "vote",
            "Client to host: elapsedMs is measured by the voting device.",
            NetMessage.VoteCast(guessedOwnerId = "p1", elapsedMs = 4_321)
        ),
        ProtocolVector(
            "state_lobby",
            "Host to one guest: its view of a lobby, every optional field left to its default.",
            NetMessage.StateSnapshot(
                Session(
                    id = "s1",
                    hostId = "p1",
                    mode = GameMode(
                        name = "Casual",
                        scoringStrategy = NoScoring,
                        importConstraint = NoConstraint,
                        sessionStructure = SingleSession,
                        revealPolicy = TimedReveal(durationMs = 45_000)
                    ),
                    players = listOf(alice),
                    state = SessionState.LOBBY
                )
            )
        ),
        ProtocolVector(
            "state_round_waiting",
            "Host to one guest: a round just drawn, closed and without a deadline until its photo is on every phone.",
            NetMessage.StateSnapshot(
                Session(
                    id = "s1",
                    hostId = "p1",
                    mode = GameMode(
                        name = "Casual",
                        scoringStrategy = NoScoring,
                        importConstraint = NoConstraint,
                        sessionStructure = SingleSession,
                        revealPolicy = TimedReveal(durationMs = 45_000)
                    ),
                    players = listOf(alice, bob),
                    currentRound = Round(
                        mediaItemId = "m1",
                        startedAt = 1_765_000_000_000,
                        choices = listOf("p1", "p2"),
                        isOpen = false
                    ),
                    roundNumber = 1,
                    state = SessionState.IN_ROUND
                )
            )
        ),
        ProtocolVector(
            "state_reveal",
            "Host to one guest: its view at reveal time, every field filled.",
            NetMessage.StateSnapshot(
                Session(
                    id = "s1",
                    hostId = "p1",
                    mode = GameMode(
                        name = "Champion",
                        scoringStrategy = PointScoring(),
                        importConstraint = MinimumPhotosConstraint(minCount = 10),
                        sessionStructure = MultiRoundTournament(totalRounds = 10),
                        revealPolicy = TimedReveal(durationMs = 30_000)
                    ),
                    players = listOf(alice, bob, chloe),
                    pickPool = listOf("m1", "m2", "m3", "m4"),
                    mediaOwners = mapOf("m1" to "p1", "m2" to "p1", "m3" to "p2", "m4" to "p3"),
                    manifestSizes = mapOf("p1" to 2, "p2" to 1, "p3" to 1),
                    playedItemIds = setOf("m3", "m1"),
                    currentRound = Round(
                        mediaItemId = "m1",
                        votes = mapOf(
                            "p2" to Vote(guessedOwnerId = "p1", elapsedMs = 1_500),
                            "p3" to Vote(guessedOwnerId = "p2", elapsedMs = 2_750)
                        ),
                        revealedOwnerId = "p1",
                        startedAt = 1_765_000_000_000,
                        deadlineAtMs = 1_765_000_030_000,
                        choices = listOf("p2", "p1", "p3")
                    ),
                    roundNumber = 2,
                    scores = mapOf("p1" to 0, "p2" to 2, "p3" to 1),
                    state = SessionState.REVEAL
                )
            )
        ),
        ProtocolVector(
            "mode_time_weighted",
            "Host to everyone: points with a bonus for the quickest and for speed, and a timed reveal.",
            NetMessage.ModeChanged(
                GameMode(
                    name = "Speed",
                    scoringStrategy = PointScoring(
                        correctGuess = 1,
                        ownPhotoRecognized = 2,
                        perPlayerFooled = 3,
                        firstCorrectBonus = 1,
                        speedBonus = SpeedBonus(maxPoints = 4, decayIntervalMs = 2_000)
                    ),
                    importConstraint = NoConstraint,
                    sessionStructure = SingleSession,
                    revealPolicy = TimedReveal(durationMs = 15_000)
                )
            )
        ),
        ProtocolVector(
            "mode_fixed_points",
            "Host to everyone: the default points, a minimum photo count, a tournament and an immediate reveal.",
            NetMessage.ModeChanged(
                GameMode(
                    name = "Competitive",
                    scoringStrategy = PointScoring(),
                    importConstraint = MinimumPhotosConstraint(minCount = 50),
                    sessionStructure = MultiRoundTournament(totalRounds = 20),
                    revealPolicy = ImmediateReveal
                )
            )
        ),
        ProtocolVector(
            "media_header",
            "Precedes a file payload and binds it to a media id; payload ids can be negative.",
            NetMessage.MediaHeader(mediaId = "m1", payloadId = -4_611_686_018_427_387_904)
        ),
        ProtocolVector(
            "request_media",
            "Host to owner: the round needs this photo now.",
            NetMessage.RequestMedia(mediaId = "m1")
        ),
        ProtocolVector(
            "photo_ready",
            "Guest to host: the round's photo is on this phone.",
            NetMessage.PhotoReady(mediaId = "m1")
        ),
        ProtocolVector(
            "renewal_offered",
            "Host to every guest, in the lobby: add new photos if you want to. It carries nothing else.",
            NetMessage.RenewalOffered
        ),
        ProtocolVector(
            "bye",
            "Sent before dropping a peer, with a reason to show.",
            NetMessage.Bye(reason = "host_left")
        )
    )

    val byName: Map<String, ProtocolVector> = all.associateBy { it.name }
}
