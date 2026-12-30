package com.randompic.game

import com.randompic.model.DEFAULT_MIN_PHOTOS
import com.randompic.model.MIN_PHOTOS_RANGE
import com.randompic.model.GameMode
import com.randompic.model.ImmediateReveal
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoConstraint
import com.randompic.model.NoScoring
import com.randompic.model.PointScoring
import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.model.TimedReveal
import com.randompic.model.totalRounds
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameEngineTest {

    private var clock = 1_000L
    private val engine = OpeningEngine(random = Random(1), now = { clock })

    private val host = Player("host1", "Host", "local", isHost = true)
    private val p2 = Player("p2", "Player 2", "e2", isHost = false)
    private val p3 = Player("p3", "Player 3", "e3", isHost = false)

    private fun session(
        mode: GameMode = competitive,
        players: List<Player> = listOf(host, p2),
        pool: List<String> = emptyList(),
        owners: Map<String, String> = emptyMap()
    ) = Session(
        id = "s1",
        hostId = host.id,
        mode = mode,
        players = players,
        pickPool = pool,
        mediaOwners = owners,
        state = SessionState.LOBBY
    )

    private val competitive = GameMode(
        "Competitive", PointScoring(), NoConstraint, SingleSession, ImmediateReveal
    )
    private val casual = GameMode(
        "Casual", NoScoring, NoConstraint, SingleSession, ImmediateReveal
    )
    private val speed = GameMode(
        "Speed", GameModePresets.Speed.scoringStrategy, NoConstraint, SingleSession, ImmediateReveal
    )

    // --- Lobby ---------------------------------------------------------------

    @Test
    fun playerJoiningTwiceDoesNotDuplicate() {
        var s = session(players = listOf(host))
        s = engine.reduce(s, GameEvent.PlayerJoined(p2))
        s = engine.reduce(s, GameEvent.PlayerJoined(p2))
        assertEquals(2, s.players.size)
    }

    @Test
    fun rejoiningRefreshesTheEndpointBinding() {
        var s = session(players = listOf(host))
        s = engine.reduce(s, GameEvent.PlayerJoined(p2))
        s = engine.reduce(s, GameEvent.PlayerJoined(p2.copy(deviceEndpointId = "e2-new")))
        assertEquals(2, s.players.size)
        assertEquals("e2-new", s.players.first { it.id == "p2" }.deviceEndpointId)
    }

    @Test
    fun blankMediaIdsAreRejectedFromTheManifest() {
        // An empty manifest used to decode to [""] and put a phantom, ownerless id in the pool.
        var s = session(players = listOf(host))
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", listOf("", "m1", "")))
        assertEquals(listOf("m1"), s.pickPool)
        assertEquals(1, s.manifestSizes["host1"])
    }

    @Test
    fun aPlayerBringsAtMostTheLargestMinimumOfPhotos() {
        // Audit S10: a giant manifest, or many small ones, cannot flood the pool.
        var s = session(players = listOf(host, p2))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", (1..MAX_PHOTOS_PER_PLAYER + 50).map { "b$it" }))
        assertEquals(MAX_PHOTOS_PER_PLAYER, s.manifestSizes["p2"])
        assertEquals((1..MAX_PHOTOS_PER_PLAYER).map { "b$it" }, s.pickPool, "the first ones are kept")

        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("b999")))
        assertEquals(MAX_PHOTOS_PER_PLAYER, s.pickPool.size, "a later manifest adds nothing more")
        assertFalse("b999" in s.mediaOwners)

        s = engine.reduce(s, GameEvent.ManifestReceived("host1", listOf("h1")))
        assertEquals("host1", s.mediaOwners["h1"], "the cap is per player")
    }

    @Test
    fun overlongOrRepeatedIdsAreRefused() {
        var s = session(players = listOf(host, p2))
        val tooLong = "x".repeat(MAX_MEDIA_ID_LENGTH + 1)
        val longest = "y".repeat(MAX_MEDIA_ID_LENGTH)
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf(tooLong, longest, "b1", "b1")))
        assertEquals(listOf(longest, "b1"), s.pickPool)
        assertEquals(2, s.manifestSizes["p2"], "a repeated id counts once")
    }

    @Test
    fun aVoteWithNoRoundOnIsIgnored() {
        val lobby = session(players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        assertEquals(lobby, engine.reduce(lobby, GameEvent.VoteSubmitted("p2", "host1", clock)))

        val inRoundWithoutOne = lobby.copy(state = SessionState.IN_ROUND, currentRound = null)
        assertEquals(inRoundWithoutOne, engine.reduce(inRoundWithoutOne, GameEvent.VoteSubmitted("p2", "host1", clock)))
        assertEquals(SessionState.REVEAL, engine.reduce(inRoundWithoutOne, GameEvent.TimeExpired).state)
    }

    @Test
    fun aMediaIdCannotBeClaimedTwice() {
        var s = session(players = listOf(host, p2))
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", listOf("m1")))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("m1", "m2")))
        assertEquals("host1", s.mediaOwners["m1"])
        assertEquals("p2", s.mediaOwners["m2"])
    }

    @Test
    fun minimumPhotosConstraintBlocksStartUntilEveryPlayerImportsEnough() {
        val champion = GameMode(
            "Champion", PointScoring(), MinimumPhotosConstraint(2),
            SingleSession, ImmediateReveal
        )
        var s = session(mode = champion)
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", listOf("m1", "m2")))
        assertFalse(engine.canStart(s))
        assertEquals(SessionState.LOBBY, engine.reduce(s, GameEvent.StartSession).state)

        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("m3", "m4")))
        assertTrue(engine.canStart(s))
        assertEquals(SessionState.IN_ROUND, engine.reduce(s, GameEvent.StartSession).state)
    }

    @Test
    fun cannotStartWithAnEmptyPool() {
        assertFalse(engine.canStart(session()))
    }

    @Test
    fun thePlayersUnderTheMinimumAreNamedInLobbyOrder() {
        val champion = GameMode(
            "Champion", PointScoring(), MinimumPhotosConstraint(2),
            SingleSession, ImmediateReveal
        )
        var s = session(mode = champion, players = listOf(host, p2, p3))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("b1", "b2")))
        s = engine.reduce(s, GameEvent.ManifestReceived("p3", listOf("c1")))

        assertEquals(listOf(host, p3), engine.playersShortOfPhotos(s))

        s = engine.reduce(s, GameEvent.ManifestReceived("host1", listOf("h1", "h2")))
        s = engine.reduce(s, GameEvent.ManifestReceived("p3", listOf("c2")))
        assertEquals(emptyList(), engine.playersShortOfPhotos(s))
    }

    @Test
    fun withoutAMinimumEveryoneIsShortUntilSomebodyImports() {
        var s = session(players = listOf(host, p2))
        assertEquals(listOf(host, p2), engine.playersShortOfPhotos(s))

        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("b1")))
        assertEquals(emptyList(), engine.playersShortOfPhotos(s))
        assertTrue(engine.canStart(s))
    }

    // --- Rounds --------------------------------------------------------------

    @Test
    fun startingASessionOpensARoundWithATimedDeadline() {
        val timed = competitive.copy(revealPolicy = TimedReveal(30_000))
        val s = engine.reduce(
            session(mode = timed, pool = listOf("m1"), owners = mapOf("m1" to "host1")),
            GameEvent.StartSession
        )
        assertEquals(SessionState.IN_ROUND, s.state)
        assertNotNull(s.currentRound)
        assertEquals(clock + 30_000, s.currentRound.deadlineAtMs)
        assertEquals(1, s.roundNumber)
    }

    @Test
    fun roundSelectionIsReproducibleForAGivenSeed() {
        val pool = listOf("m1", "m2", "m3", "m4", "m5")
        fun pick() = OpeningEngine(random = Random(42), now = { clock })
            .reduce(session(pool = pool), GameEvent.StartSession)
            .currentRound?.mediaItemId

        assertEquals(pick(), pick())
    }

    @Test
    fun theRoundWaitsForTheOwnersVoteToo() {
        // Spec §1: everyone votes on every photo, the owner included.
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)

        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "host1", clock))
        assertEquals(SessionState.IN_ROUND, s.state, "The owner has not voted yet")

        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", clock))
        assertEquals(SessionState.REVEAL, s.state)
    }

    @Test
    fun theOwnersVoteIsRecorded() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", clock))
        assertEquals("p2", s.currentRound!!.votes["host1"]!!.guessedOwnerId)
        assertEquals(SessionState.IN_ROUND, s.state)
    }

    @Test
    fun aPlayerCannotChangeTheirVote() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "p3", clock + 5_000))
        assertEquals("host1", s.currentRound!!.votes["p2"]!!.guessedOwnerId)
    }

    @Test
    fun timeExpiringRevealsTheRound() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.TimeExpired)
        assertEquals(SessionState.REVEAL, s.state)
    }

    @Test
    fun aPlayerLeavingMidRoundUnblocksTheReveal() {
        // Previously the round waited on a vote that could never arrive, hanging the game.
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", clock))
        assertEquals(SessionState.IN_ROUND, s.state)

        s = engine.reduce(s, GameEvent.PlayerLeft("p3"))
        assertEquals(SessionState.REVEAL, s.state)
        assertEquals(2, s.players.size)
    }

    @Test
    fun aLeavingPlayersVoteIsDiscarded() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))
        assertNull(s.currentRound!!.votes["p2"])
    }

    @Test
    fun aDepartedPlayersUnplayedPhotosLeaveTheDraw() {
        var s = session(
            players = listOf(host, p2, p3),
            pool = listOf("h1", "b1", "b2"),
            owners = mapOf("h1" to "host1", "b1" to "p2", "b2" to "p2")
        ).copy(manifestSizes = mapOf("host1" to 1, "p2" to 2))
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))

        assertEquals(listOf("h1"), s.pickPool)
        assertEquals(mapOf("h1" to "host1"), s.mediaOwners)
        assertNull(s.manifestSizes["p2"], "a rejoin counts their photos again from zero")

        // Every round that follows shows the host's photo only, then the game ends.
        s = engine.reduce(s, GameEvent.StartSession)
        assertEquals("h1", s.currentRound!!.mediaItemId)
        s = engine.reduce(s, GameEvent.TimeExpired)
        s = engine.reduce(s, GameEvent.NextRound)
        assertEquals(SessionState.ENDED, s.state)
    }

    @Test
    fun aDepartedPlayersPhotosNeverComeUpMidGame() {
        val pool = (1..6).map { "h$it" } + (1..6).map { "b$it" }
        var s = session(
            players = listOf(host, p2, p3),
            pool = pool,
            owners = pool.associateWith { if (it.startsWith("h")) "host1" else "p2" }
        )
        s = engine.reduce(s, GameEvent.StartSession)
        // Leave while a host photo is on screen, so the round itself goes on.
        while (s.mediaOwners[s.currentRound!!.mediaItemId] != "host1") {
            s = engine.reduce(s, GameEvent.TimeExpired)
            s = engine.reduce(s, GameEvent.NextRound)
        }
        val shownBefore = s.playedItemIds
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))
        assertEquals(SessionState.IN_ROUND, s.state)

        val shownAfter = mutableListOf<String>()
        while (s.state != SessionState.ENDED) {
            s = engine.reduce(s, GameEvent.TimeExpired)
            s = engine.reduce(s, GameEvent.NextRound)
            s.currentRound?.let { shownAfter += it.mediaItemId }
        }
        assertTrue(shownAfter.none { it.startsWith("b") }, "shown after p2 left: $shownAfter")
        assertTrue(shownBefore.filter { it.startsWith("b") }.all { s.mediaOwners[it] == "p2" }, "played photos keep their owner")
    }

    @Test
    fun theRoundIsSkippedWhenItsPhotosOwnerLeaves() {
        var s = startOnBobsPhoto()
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "p2", clock))

        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))

        assertEquals(SessionState.IN_ROUND, s.state, "the next photo is on screen at once")
        assertEquals("h1", s.currentRound!!.mediaItemId)
        assertEquals(1, s.roundNumber, "the skipped round does not count")
        assertTrue(s.currentRound!!.votes.isEmpty(), "votes on the skipped photo are dropped")
        assertTrue(s.scores.isEmpty(), "nobody scores on a skipped round")
    }

    @Test
    fun theGameEndsWhenTheLeaversPhotoWasTheLastOne() {
        var s = session(players = listOf(host, p2), pool = listOf("b1"), owners = mapOf("b1" to "p2"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))
        assertEquals(SessionState.ENDED, s.state)
        assertNull(s.currentRound)
        assertEquals(0, s.roundNumber)
    }

    @Test
    fun aRevealOfTheLeaversPhotoStaysOnScreen() {
        var s = startOnBobsPhoto()
        s = engine.reduce(s, GameEvent.TimeExpired)
        val revealed = s.currentRound!!.revealedOwnerId
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))
        assertEquals(SessionState.REVEAL, s.state)
        assertEquals("p2", revealed)
        assertEquals(revealed, s.currentRound!!.revealedOwnerId)
    }

    @Test
    fun aPhotoThatCannotArriveSkipsItsRound() {
        var s = startOnBobsPhoto()
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "p2", clock))

        s = engine.reduce(s, GameEvent.MediaUnavailable("b1"))

        assertEquals(SessionState.IN_ROUND, s.state, "the next photo is on screen at once")
        assertEquals("h1", s.currentRound!!.mediaItemId)
        assertEquals(1, s.roundNumber, "the skipped round does not count")
        assertTrue(s.currentRound!!.votes.isEmpty(), "votes on the skipped photo are dropped")
        assertTrue("b1" in s.playedItemIds, "the skipped photo does not come back")
        assertEquals(listOf(host, p2, p3), s.players, "its owner stays in the game")
    }

    @Test
    fun anotherPhotoThanTheRoundsChangesNothing() {
        val s = startOnBobsPhoto()

        assertEquals(s, engine.reduce(s, GameEvent.MediaUnavailable("h1")))
        val revealed = engine.reduce(s, GameEvent.TimeExpired)
        assertEquals(revealed, engine.reduce(revealed, GameEvent.MediaUnavailable("b1")), "a shown result stays")
    }

    @Test
    fun theGameEndsWhenTheMissingPhotoWasTheLastOne() {
        var s = session(players = listOf(host, p2), pool = listOf("b1"), owners = mapOf("b1" to "p2"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.MediaUnavailable("b1"))
        assertEquals(SessionState.ENDED, s.state)
        assertEquals(0, s.roundNumber)
    }

    /** Three players, p2's photo "b1" on screen first, the host's "h1" still to come. */
    private fun startOnBobsPhoto(): Session {
        val lobby = session(players = listOf(host, p2, p3), pool = listOf("b1", "h1"), owners = mapOf("b1" to "p2", "h1" to "host1"))
        return generateSequence { engine.reduce(lobby, GameEvent.StartSession) }
            .first { it.currentRound?.mediaItemId == "b1" }
    }

    // --- Scoring -------------------------------------------------------------

    @Test
    fun fixedScoringAwardsOnePointPerCorrectGuess() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", clock))
        assertEquals(1, s.scores["p2"])
        assertEquals(1, s.scores["p3"])
        assertNull(s.scores["host1"], "Owner fooled nobody and did not recognize their photo")
    }

    @Test
    fun ownerScoresOnePointPerFooledPlayer() {
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "p3", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "p2", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p3", clock))
        assertEquals(2, s.scores["host1"], "Two fooled players; the owner's own wrong guess fools no one")
        assertNull(s.scores["p2"])
    }

    @Test
    fun anOwnerWhoRecognizesTheirPhotoScoresLikeAnyCorrectGuess() {
        // Decided by the project owner on 2026-12-10: players do not always recognize their own
        // photos, so the owner's correct guess scores too.
        var s = session(players = listOf(host, p2, p3), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "p3", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p3", "host1", clock))
        assertEquals(2, s.scores["host1"], "1 for recognizing their photo + 1 for fooling p2")
        assertEquals(1, s.scores["p3"])
        assertNull(s.scores["p2"])
    }

    @Test
    fun theOwnersCorrectGuessIsTimeWeightedLikeTheOthers() {
        var s = session(mode = speed, players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        val startedAt = s.currentRound!!.startedAt

        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", startedAt + 2_000))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "p2", startedAt))
        assertEquals(4 + 1, s.scores["host1"], "4 time-weighted points + 1 for fooling p2")
    }

    @Test
    fun casualModeRecordsNoScoresAtAll() {
        // Gating on `ownerId != null` instead of the strategy inserted zero entries and made
        // ScoreScreen render a leaderboard for a deliberately score-free mode.
        var s = session(mode = casual, players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", clock))
        assertEquals(SessionState.REVEAL, s.state)
        assertTrue(s.scores.isEmpty(), "Casual mode must leave scores empty")
    }

    @Test
    fun timeWeightedScoringDecaysWithTheVotersOwnTimestamp() {
        var s = session(mode = speed, players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        val startedAt = s.currentRound!!.startedAt

        // 4s elapsed -> 5 - (4000/2000) = 3 points.
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", startedAt))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", startedAt + 4_000))
        assertEquals(3, s.scores["p2"])
    }

    @Test
    fun timeWeightedScoringIsFlooredAtTheMinimum() {
        var s = session(mode = speed, players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        val startedAt = s.currentRound!!.startedAt

        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", startedAt))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", startedAt + 600_000))
        assertEquals(1, s.scores["p2"])
    }

    @Test
    fun aVoteTimestampedBeforeTheRoundStartCannotExceedTheMaximum() {
        var s = session(mode = speed, players = listOf(host, p2), pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        val startedAt = s.currentRound!!.startedAt

        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", startedAt))
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", startedAt - 60_000))
        assertEquals(5, s.scores["p2"])
    }

    // --- Session structure ---------------------------------------------------

    @Test
    fun sessionEndsWhenThePoolIsExhausted() {
        var s = session(pool = listOf("m1"), owners = mapOf("m1" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", clock))
        s = engine.reduce(s, GameEvent.NextRound)
        assertEquals(SessionState.ENDED, s.state)
        assertNull(s.currentRound)
    }

    @Test
    fun tournamentEndsAfterTheConfiguredNumberOfRounds() {
        val tournament = competitive.copy(sessionStructure = MultiRoundTournament(totalRounds = 2))
        var s = session(
            mode = tournament,
            pool = listOf("m1", "m2", "m3", "m4"),
            owners = mapOf("m1" to "host1", "m2" to "host1", "m3" to "host1", "m4" to "host1")
        )
        s = engine.reduce(s, GameEvent.StartSession)
        assertEquals(1, s.roundNumber)
        s = engine.reduce(s, GameEvent.TimeExpired)
        s = engine.reduce(s, GameEvent.NextRound)
        assertEquals(2, s.roundNumber)
        s = engine.reduce(s, GameEvent.TimeExpired)
        s = engine.reduce(s, GameEvent.NextRound)
        assertEquals(SessionState.ENDED, s.state)
    }

    /** A lobby ready to play: ten photos, no minimum. */
    private fun readyLobby() =
        session(pool = List(10) { "m$it" }, owners = List(10) { "m$it" to "host1" }.toMap())

    @Test
    fun theHostSetsTheRoundsWithinFiveAndTwenty() {
        // Issue #234.
        fun roundsAfter(rounds: Int) = engine.reduce(session(), GameEvent.RoundsChanged(rounds)).mode.totalRounds

        assertEquals(15, roundsAfter(15))
        assertEquals(5, roundsAfter(1), "below the range")
        assertEquals(20, roundsAfter(200), "above the range")
    }

    @Test
    fun theHostsRoundsSurviveAChangeOfModeAndAGame() {
        var s = engine.reduce(readyLobby(), GameEvent.RoundsChanged(5))
        s = engine.reduce(s, GameEvent.ModeChanged(GameModePresets.Champion.withoutMinimum()))
        assertEquals("Champion", s.mode.name)
        assertEquals(5, s.mode.totalRounds)

        s = engine.reduce(s, GameEvent.StartSession)
        assertEquals(s, engine.reduce(s, GameEvent.RoundsChanged(20)), "the rounds are set in the lobby")
        repeat(5) {
            assertEquals(SessionState.IN_ROUND, s.state)
            s = engine.reduce(s, GameEvent.TimeExpired)
            s = engine.reduce(s, GameEvent.NextRound)
        }
        assertEquals(SessionState.ENDED, s.state)

        s = engine.reduce(s, GameEvent.ReturnToLobby)
        assertEquals(5, s.mode.totalRounds, "and stay for the next game")
    }

    @Test
    fun aModeThatPlaysEveryPhotoKeepsDoingSo() {
        val everyPhoto = competitive.copy(sessionStructure = SingleSession)
        val s = engine.reduce(engine.reduce(session(), GameEvent.RoundsChanged(5)), GameEvent.ModeChanged(everyPhoto))
        assertNull(s.mode.totalRounds)
    }

    @Test
    fun endingTheGameDuringARoundKeepsTheScoresAndGivesNoPointForIt() {
        // Issue #234.
        var s = engine.reduce(readyLobby(), GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", clock))
        s = engine.reduce(s, GameEvent.NextRound)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        assertEquals(SessionState.IN_ROUND, s.state)

        s = engine.reduce(s, GameEvent.EndGame)

        assertEquals(SessionState.ENDED, s.state)
        assertNull(s.currentRound)
        assertEquals(1, s.scores["p2"], "the first round only")
        assertEquals(SessionState.LOBBY, engine.reduce(s, GameEvent.ReturnToLobby).state)
    }

    @Test
    fun endingTheGameWorksOnAResultAndDoesNothingOutsideAGame() {
        var s = readyLobby()
        assertEquals(s, engine.reduce(s, GameEvent.EndGame), "nothing to end in the lobby")
        s = engine.reduce(engine.reduce(s, GameEvent.StartSession), GameEvent.TimeExpired)
        assertEquals(SessionState.REVEAL, s.state)

        s = engine.reduce(s, GameEvent.EndGame)

        assertEquals(SessionState.ENDED, s.state)
        assertEquals(s, engine.reduce(s, GameEvent.EndGame))
    }

    @Test
    fun returningToLobbyClearsScoresAndPlayedItems() {
        // Scores used to carry over, making "Final Scores" cumulative across games.
        var s = session(pool = listOf("m1", "m2"), owners = mapOf("m1" to "host1", "m2" to "host1"))
        s = engine.reduce(s, GameEvent.StartSession)
        s = engine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", clock))
        s = engine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", clock))
        assertEquals(1, s.scores["p2"])

        s = engine.reduce(s, GameEvent.ReturnToLobby)
        assertEquals(SessionState.LOBBY, s.state)
        assertTrue(s.scores.isEmpty())
        assertTrue(s.playedItemIds.isEmpty())
        assertEquals(0, s.roundNumber)
        assertNull(s.currentRound)
        assertEquals(2, s.pickPool.size, "Pool survives so the next game can reuse it")
    }

    @Test
    fun modeChangeIsAppliedInTheLobby() {
        val s = engine.reduce(session(), GameEvent.ModeChanged(speed))
        assertEquals("Speed", s.mode.name)
    }

    // --- Minimum of photos (decision D1) -------------------------------------------------------

    private fun withMinimum(minCount: Int) = competitive.copy(importConstraint = MinimumPhotosConstraint(minCount))

    @Test
    fun theHostSetsTheMinimumWithinTwentyAndAHundred() {
        val lobby = session(mode = withMinimum(DEFAULT_MIN_PHOTOS))

        fun minimumAfter(minCount: Int) =
            (engine.reduce(lobby, GameEvent.MinimumPhotosChanged(minCount)).mode.importConstraint as MinimumPhotosConstraint).minCount

        assertEquals(30, minimumAfter(30))
        assertEquals(20, minimumAfter(20))
        assertEquals(100, minimumAfter(100))
        assertEquals(20, minimumAfter(5), "below the range")
        assertEquals(100, minimumAfter(500), "above the range")
    }

    @Test
    fun aGameStartsOnlyOnceEveryoneHasTheMinimum() {
        var s = session(mode = withMinimum(50), players = listOf(host, p2))
        s = engine.reduce(s, GameEvent.MinimumPhotosChanged(20))
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", List(20) { "h$it" }))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", List(19) { "b$it" }))
        assertFalse(engine.canStart(s))
        assertEquals(SessionState.LOBBY, engine.reduce(s, GameEvent.StartSession).state)

        s = engine.reduce(s, GameEvent.ManifestReceived("p2", listOf("b19")))
        assertTrue(engine.canStart(s))
        assertEquals(SessionState.IN_ROUND, engine.reduce(s, GameEvent.StartSession).state)
    }

    @Test
    fun raisingTheMinimumBlocksAStartThatWasAllowed() {
        var s = session(mode = withMinimum(20), players = listOf(host, p2))
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", List(20) { "h$it" }))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", List(20) { "b$it" }))
        assertTrue(engine.canStart(s))

        s = engine.reduce(s, GameEvent.MinimumPhotosChanged(21))
        assertFalse(engine.canStart(s))
    }

    @Test
    fun theHostsMinimumSurvivesAChangeOfMode() {
        var s = session(mode = withMinimum(DEFAULT_MIN_PHOTOS))
        s = engine.reduce(s, GameEvent.MinimumPhotosChanged(30))

        s = engine.reduce(s, GameEvent.ModeChanged(GameModePresets.Champion))

        assertEquals("Champion", s.mode.name)
        assertEquals(MinimumPhotosConstraint(30), s.mode.importConstraint)
    }

    @Test
    fun theMinimumCannotChangeOnceTheGameHasStarted() {
        var s = session(mode = withMinimum(20), players = listOf(host, p2))
        s = engine.reduce(s, GameEvent.ManifestReceived("host1", List(20) { "h$it" }))
        s = engine.reduce(s, GameEvent.ManifestReceived("p2", List(20) { "b$it" }))
        s = engine.reduce(s, GameEvent.StartSession)

        assertEquals(s, engine.reduce(s, GameEvent.MinimumPhotosChanged(100)))
    }

    @Test
    fun aPlayerCanBringTheLargestMinimum() {
        // And more: the renewals add new photos between games (spec §4).
        assertTrue(MAX_PHOTOS_PER_PLAYER >= MIN_PHOTOS_RANGE.last)
        assertEquals(300, MAX_PHOTOS_PER_PLAYER, "three times the largest minimum (spec §4)")
    }

    // --- Freshness across the games of a session (spec §1 and §4, issue #203) ------------------

    /** Plays one round with the host alone, votes, and comes back to the lobby. Returns the photo. */
    private fun OpeningEngine.playOneRound(lobby: Session): Pair<String, Session> {
        var s = reduce(lobby, GameEvent.StartSession)
        val photo = assertNotNull(s.currentRound).mediaItemId
        s = reduce(s, GameEvent.VoteSubmitted("host1", "host1", 0))
        assertEquals(SessionState.REVEAL, s.state)
        return photo to reduce(s, GameEvent.ReturnToLobby)
    }

    @Test
    fun aPhotoShownInAnEarlierGameComesUpAQuarterAsOften() {
        val random = Random(2_032)
        val lobby = session(players = listOf(host), pool = listOf("a", "b"), owners = mapOf("a" to "host1", "b" to "host1"))
        var fresh = 0
        var shownBefore = 0
        repeat(4_000) {
            // A new session each time: the first game shows one photo, the second draws again.
            val sessionEngine = OpeningEngine(random = random, now = { clock })
            val (first, back) = sessionEngine.playOneRound(lobby)
            val (second, _) = sessionEngine.playOneRound(back)
            if (second == first) shownBefore++ else fresh++
        }

        val ratio = fresh.toDouble() / shownBefore
        assertTrue(ratio in 3.4..4.7, "weight 1 ÷ (1 + 3 × 1): fresh $fresh, shown before $shownBefore")
    }

    @Test
    fun theFreshnessPenaltyIsASetting() {
        val random = Random(2_033)
        val lobby = session(players = listOf(host), pool = listOf("a", "b"), owners = mapOf("a" to "host1", "b" to "host1"))
        var again = 0
        repeat(1_000) {
            val sessionEngine = OpeningEngine(random = random, now = { clock }, freshnessPenalty = 0)
            val (first, back) = sessionEngine.playOneRound(lobby)
            if (sessionEngine.playOneRound(back).first == first) again++
        }
        assertTrue(again in 420..580, "no penalty: an even draw, $again of 1 000")
    }

    @Test
    fun aGameNeverShowsAPhotoTwiceEvenWithHistory() {
        val sessionEngine = OpeningEngine(random = Random(7), now = { clock })
        val pool = (1..6).map { "m$it" }
        var lobby = session(players = listOf(host), pool = pool, owners = pool.associateWith { "host1" })
        repeat(3) { lobby = sessionEngine.playOneRound(lobby).second }

        var s = sessionEngine.reduce(lobby, GameEvent.StartSession)
        val shown = mutableListOf<String>()
        while (s.state == SessionState.IN_ROUND) {
            shown += s.currentRound!!.mediaItemId
            s = sessionEngine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", 0))
            s = sessionEngine.reduce(s, GameEvent.NextRound)
        }
        assertEquals(pool.sorted(), shown.sorted(), "each photo once in the game")
    }

    @Test
    fun theEvenDrawBetweenPlayersStaysWithHistory() {
        // p2's only photo was shown before: p2 still owns about half of the first rounds.
        val random = Random(2_034)
        val pool = listOf("h1", "h2", "h3", "b1")
        val owners = mapOf("h1" to "host1", "h2" to "host1", "h3" to "host1", "b1" to "p2")
        var p2First = 0
        repeat(2_000) {
            val sessionEngine = OpeningEngine(random = random, now = { clock })
            var s = sessionEngine.reduce(session(players = listOf(host, p2), pool = pool, owners = owners), GameEvent.StartSession)
            while (s.currentRound?.mediaItemId != "b1") {
                s = sessionEngine.reduce(s, GameEvent.VoteSubmitted("host1", "host1", 0))
                s = sessionEngine.reduce(s, GameEvent.VoteSubmitted("p2", "host1", 0))
                s = sessionEngine.reduce(s, GameEvent.NextRound)
            }
            s = sessionEngine.reduce(s, GameEvent.VoteSubmitted("host1", "p2", 0))
            s = sessionEngine.reduce(s, GameEvent.VoteSubmitted("p2", "p2", 0))
            s = sessionEngine.reduce(s, GameEvent.ReturnToLobby)
            if (sessionEngine.reduce(s, GameEvent.StartSession).currentRound?.mediaItemId == "b1") p2First++
        }
        assertTrue(p2First in 900..1_100, "the player is drawn first, then their photo: $p2First of 2 000")
    }

    // --- Even draw (issue #28) -----------------------------------------------------------------

    /** A started game where the host owns 50 photos and p2 owns 5. */
    private fun unevenGame(engine: OpeningEngine): Session {
        val hostPhotos = List(50) { "h$it" }
        val p2Photos = List(5) { "q$it" }
        var s = session(
            pool = hostPhotos + p2Photos,
            owners = hostPhotos.associateWith { host.id } + p2Photos.associateWith { p2.id }
        )
        s = engine.reduce(s, GameEvent.StartSession)
        return s
    }

    @Test
    fun eachPlayerOwnsAboutHalfOfTheFirstRoundsWhateverTheyImported() {
        var p2Rounds = 0
        val games = 2_000
        repeat(games) { seed ->
            val s = unevenGame(OpeningEngine(random = Random(seed), now = { clock }))
            if (s.mediaOwners[s.currentRound!!.mediaItemId] == p2.id) p2Rounds++
        }
        // A flat draw would give p2 about 5 / 55, some 180 games out of 2 000.
        assertTrue(p2Rounds in 900..1_100, "p2 owned the first round in $p2Rounds games of $games")
    }

    @Test
    fun theSmallerCollectionIsPlayedOutFirstAndNoPhotoComesTwice() {
        val engine = OpeningEngine(random = Random(42), now = { clock })
        var s = unevenGame(engine)
        val played = mutableListOf<String>()
        while (s.state == SessionState.IN_ROUND) {
            played += s.currentRound!!.mediaItemId
            s = engine.reduce(s, GameEvent.TimeExpired)
            s = engine.reduce(s, GameEvent.NextRound)
        }

        assertEquals(55, played.size)
        assertEquals(55, played.toSet().size, "a photo came twice")
        // With an even draw, p2's 5 photos are all out well before the 50 of the host.
        val lastOfP2 = played.indexOfLast { it.startsWith("q") }
        assertTrue(lastOfP2 < 25, "p2's last photo came at round ${lastOfP2 + 1}")
    }

    @Test
    fun onceAPlayerHasNoPhotoLeftTheOthersKeepPlaying() {
        val engine = OpeningEngine(random = Random(7), now = { clock })
        var s = session(pool = listOf("h1", "h2", "h3", "q1"), owners = mapOf("h1" to host.id, "h2" to host.id, "h3" to host.id, "q1" to p2.id))
        s = engine.reduce(s, GameEvent.StartSession)
        val owners = mutableListOf<String>()
        while (s.state == SessionState.IN_ROUND) {
            owners += s.mediaOwners.getValue(s.currentRound!!.mediaItemId)
            s = engine.reduce(s, GameEvent.TimeExpired)
            s = engine.reduce(s, GameEvent.NextRound)
        }

        assertEquals(listOf(host.id, host.id, host.id, p2.id).sorted(), owners.sorted())
        assertEquals(SessionState.ENDED, s.state)
    }

    // --- Vote choices (spec §1) ---------------------------------------------------------------

    private val eightPlayers = listOf(host) + (2..8).map { Player("p$it", "Player $it", "e$it", isHost = false) }

    /** A game of [players], one photo each, started on its first round. */
    private fun startedWith(players: List<Player>, mode: GameMode = competitive, engine: OpeningEngine = this.engine): Session {
        val owners = players.associate { "m-${it.id}" to it.id }
        return engine.reduce(session(mode = mode, players = players, pool = owners.keys.toList(), owners = owners), GameEvent.StartSession)
    }

    @Test
    fun withEightPlayersTheVoteOffersFourNamesTheOwnerAlwaysAmongThem() {
        var s = startedWith(eightPlayers)
        repeat(8) {
            val round = assertNotNull(s.currentRound)
            val owner = s.mediaOwners.getValue(round.mediaItemId)
            assertEquals(4, round.choices.size)
            assertEquals(4, round.choices.toSet().size, "no name twice")
            assertTrue(owner in round.choices, "the owner is offered")
            assertTrue(round.choices.all { id -> eightPlayers.any { it.id == id } })
            s = engine.reduce(engine.reduce(s, GameEvent.TimeExpired), GameEvent.NextRound)
        }
    }

    @Test
    fun theOwnersPlaceAmongTheChoicesVaries() {
        val places = (1..40).map { seed ->
            val s = startedWith(eightPlayers, engine = OpeningEngine(random = Random(seed), now = { clock }))
            val round = assertNotNull(s.currentRound)
            round.choices.indexOf(s.mediaOwners.getValue(round.mediaItemId))
        }.toSet()
        assertEquals(setOf(0, 1, 2, 3), places)
    }

    @Test
    fun withFourPlayersOrFewerEveryoneIsOfferedInTheLobbysOrder() {
        val four = eightPlayers.take(4)
        assertEquals(four.map { it.id }, assertNotNull(startedWith(four).currentRound).choices)
        assertEquals(listOf(host.id, p2.id), assertNotNull(startedWith(listOf(host, p2)).currentRound).choices)
    }

    @Test
    fun theNumberOfNamesIsARuleOfTheMode() {
        val three = assertNotNull(startedWith(eightPlayers, competitive.copy(voteChoices = 3)).currentRound)
        assertEquals(3, three.choices.size)
        val tooFew = assertNotNull(startedWith(eightPlayers, competitive.copy(voteChoices = 0)).currentRound)
        assertEquals(2, tooFew.choices.size, "the owner and at least one other")
    }

    @Test
    fun aVoteForANameThatWasNotOfferedIsIgnored() {
        val s = startedWith(eightPlayers)
        val round = assertNotNull(s.currentRound)
        val notOffered = eightPlayers.first { it.id !in round.choices }.id

        val after = engine.reduce(s, GameEvent.VoteSubmitted(host.id, notOffered, 1_000))

        assertEquals(emptyMap(), assertNotNull(after.currentRound).votes)
        val offered = engine.reduce(s, GameEvent.VoteSubmitted(host.id, round.choices.first(), 1_000))
        assertEquals(setOf(host.id), assertNotNull(offered.currentRound).votes.keys)
    }

    @Test
    fun theVoteShowsTheOfferedPlayersInTheRoundsOrder() {
        val s = startedWith(eightPlayers)
        val round = assertNotNull(s.currentRound)

        assertEquals(round.choices, s.voteOptions().map { it.id })
        val withoutOne = s.copy(players = s.players.filter { it.id != round.choices.last() })
        assertEquals(round.choices.dropLast(1), withoutOne.voteOptions().map { it.id }, "a player who left is not offered")
        assertEquals(s.players, s.copy(currentRound = round.copy(choices = emptyList())).voteOptions())
    }

    // --- Players who drop and come back (issue #236) ----------------------------

    /** Three players with two photos each, in the first round. */
    private fun inFirstRound(): Session {
        var s = session(players = listOf(host, p2, p3))
        listOf("host1" to "h", "p2" to "b", "p3" to "c").forEach { (id, letter) ->
            s = engine.reduce(s, GameEvent.ManifestReceived(id, listOf("${letter}1", "${letter}2")))
        }
        return engine.reduce(s, GameEvent.StartSession)
    }

    private fun Session.ownerOnScreen(): String = mediaOwners.getValue(currentRound!!.mediaItemId)

    @Test
    fun aPlayerAwayKeepsTheirPlaceAndIsNotWaitedFor() {
        var s = inFirstRound()
        val away = s.players.first { it.id != s.ownerOnScreen() }.id
        s = engine.reduce(s, GameEvent.PlayerAway(away))
        assertEquals(3, s.players.size)
        s.players.filter { it.id != away }.forEach { s = engine.reduce(s, GameEvent.VoteSubmitted(it.id, s.ownerOnScreen(), 10)) }
        assertEquals(SessionState.REVEAL, s.state)

        // Neither their photos nor their name come up while they are away.
        s = engine.reduce(s, GameEvent.NextRound)
        while (s.state == SessionState.IN_ROUND) {
            assertTrue(s.ownerOnScreen() != away)
            assertTrue(away !in s.currentRound!!.choices)
            s = engine.reduce(engine.reduce(s, GameEvent.TimeExpired), GameEvent.NextRound)
        }
        assertEquals(SessionState.ENDED, s.state)
        assertTrue(s.pickPool.any { it !in s.playedItemIds }, "their photos waited for them")
    }

    @Test
    fun thePhotosAPlayerStillHasComeBackWithThem() {
        var s = inFirstRound()
        val away = s.players.first { it.id != s.ownerOnScreen() }.id
        val (still, lost) = s.pickPool.filter { s.mediaOwners[it] == away }
        s = engine.reduce(s, GameEvent.PlayerAway(away))
        s = engine.reduce(s, GameEvent.ManifestReceived(away, listOf(still)))
        assertTrue(away in s.photosAwayPlayerIds, "not before they are back")

        s = engine.reduce(s, GameEvent.PlayerJoined(s.players.first { it.id == away }))
        assertTrue(s.awayPlayerIds.isEmpty())
        s = engine.reduce(s, GameEvent.ManifestReceived(away, listOf(still, "new")))
        assertTrue(s.photosAwayPlayerIds.isEmpty())
        assertEquals(away, s.mediaOwners[still])
        assertFalse(lost in s.mediaOwners || lost in s.pickPool)
        assertFalse("new" in s.pickPool, "new photos wait for the lobby")
        assertEquals(1, s.manifestSizes[away])

        assertEquals(s, engine.reduce(s, GameEvent.ManifestReceived(away, listOf("late"))), "once only")
    }

    @Test
    fun theRoundOfAPlayerAwayGoesOnIfTheHostHasTheirPhoto() {
        val s = inFirstRound()
        val owner = s.ownerOnScreen()
        val photo = s.currentRound!!.mediaItemId
        assertEquals(photo, engine.reduce(s, GameEvent.PlayerAway(owner)).currentRound?.mediaItemId)

        val skipped = engine.reduce(s, GameEvent.PlayerAway(owner, roundPhotoLost = true))
        assertTrue(skipped.currentRound!!.mediaItemId != photo)
        assertEquals(1, skipped.roundNumber)
    }

    @Test
    fun thoseStillAwayLeaveWithTheGame() {
        var s = inFirstRound()
        val away = s.players.first { !it.isHost }.id
        s = engine.reduce(s, GameEvent.PlayerAway(away))
        s = engine.reduce(engine.reduce(s, GameEvent.TimeExpired), GameEvent.ReturnToLobby)
        assertEquals(SessionState.LOBBY, s.state)
        assertTrue(s.players.none { it.id == away })
        assertTrue(s.mediaOwners.values.none { it == away })
        assertTrue(s.pickPool.all { it in s.mediaOwners })
        assertFalse(away in s.manifestSizes)
        assertTrue(s.awayPlayerIds.isEmpty() && s.photosAwayPlayerIds.isEmpty())
    }

    @Test
    fun aPhotoPlayedBeforeItsOwnerLeftIsNotInTheNextGame() {
        var s = inFirstRound()
        while (s.ownerOnScreen() != "p2") s = engine.reduce(engine.reduce(s, GameEvent.TimeExpired), GameEvent.NextRound)
        s = engine.reduce(s, GameEvent.TimeExpired)
        s = engine.reduce(s, GameEvent.PlayerLeft("p2"))
        s = engine.reduce(s, GameEvent.ReturnToLobby)
        assertTrue(s.mediaOwners.values.none { it == "p2" })
        assertTrue(s.pickPool.all { it in s.mediaOwners }, "nobody could send it")
    }

    @Test
    fun onlyThePlayersOfTheGameCountInIt() {
        val s = inFirstRound()
        val stranger = Player("p9", "Stranger", "e9", isHost = false)
        assertEquals(s, engine.reduce(s, GameEvent.PlayerJoined(stranger)))
        assertEquals(s, engine.reduce(s, GameEvent.ManifestReceived("p9", listOf("x1"))))
        assertEquals(s, engine.reduce(s, GameEvent.VoteSubmitted("p9", s.ownerOnScreen(), 10)))
        val lobby = session(players = listOf(host))
        assertEquals(lobby, engine.reduce(lobby, GameEvent.ManifestReceived("p9", listOf("x1"))))
    }
}
