package com.randompic.game

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.SkipReason
import com.randompic.model.GameMode
import com.randompic.model.ImmediateReveal
import com.randompic.model.MIN_PHOTOS_RANGE
import com.randompic.model.MIN_VOTE_CHOICES
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoConstraint
import com.randompic.model.NoScoring
import com.randompic.model.PointScoring
import com.randompic.model.ROUNDS_RANGE
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.TimedReveal
import com.randompic.model.Vote
import kotlin.random.Random

sealed class GameEvent {
    data class PlayerJoined(val player: Player) : GameEvent()
    data class PlayerLeft(val playerId: String) : GameEvent()
    data class ManifestReceived(val playerId: String, val mediaIds: List<String>) : GameEvent()
    data class ModeChanged(val mode: GameMode) : GameEvent()

    /** The host's minimum of photos per player, brought within [MIN_PHOTOS_RANGE] (decision D1). */
    data class MinimumPhotosChanged(val minCount: Int) : GameEvent()

    /** The host's number of rounds, brought within [ROUNDS_RANGE] (issue #234). */
    data class RoundsChanged(val totalRounds: Int) : GameEvent()
    data object StartSession : GameEvent()
    data object NextRound : GameEvent()
    data object ReturnToLobby : GameEvent()

    /** The host ends the game before its last round (issue #234): the round on screen gives no points. */
    data object EndGame : GameEvent()

    /**
     * The round's photo is on the phones, or was waited for long enough: it shows on all of them at
     * once, and the time to answer starts (decision D9).
     */
    data object OpenRound : GameEvent()

    /**
     * [elapsedMs] is elapsed round time, computed by the voting device to avoid clock skew.
     */
    data class VoteSubmitted(
        val playerId: String,
        val guessedOwnerId: String,
        val elapsedMs: Long
    ) : GameEvent()

    /** Round timer elapsed; force the reveal so a silent or dropped player cannot stall the game. */
    data object TimeExpired : GameEvent()

    /**
     * The connection to a player dropped, and they may come back (issue #236): during a game they
     * keep their place and their score, and a [PlayerJoined] brings them back. In the lobby they
     * simply leave. [roundPhotoLost] when the current round shows their photo and the host lacks it.
     */
    data class PlayerAway(val playerId: String, val roundPhotoLost: Boolean = false) : GameEvent()

    /**
     * The photo [mediaId] cannot reach the host in time (spec §8): its round, if it is the current
     * one, is skipped rather than shown without a photo or left waiting.
     */
    data class MediaUnavailable(val mediaId: String) : GameEvent()
}

/**
 * The most photos one player can bring to a session (audit S10): the top of the host's minimum range
 * (decision D1) and room for the renewals that add new photos between games (spec §4). Not a limit
 * on the gallery.
 */
const val MAX_PHOTOS_PER_PLAYER: Int = 300

/**
 * k in a photo's freshness weight, 1 ÷ (1 + k × the games of the session that showed it) (spec §4):
 * a photo never shown comes up 4 times as often as one shown once. Tuned after playtests.
 */
const val DEFAULT_FRESHNESS_PENALTY: Int = 3

/** Longer media ids are refused: the apps make 36-character UUIDs. */
const val MAX_MEDIA_ID_LENGTH: Int = 64

/**
 * Reducer over [Session]. Holds no platform dependencies and no clock or RNG access of its own —
 * both are injected so that rounds are reproducible under test. Its one memory is how many earlier
 * games of the session showed each photo, for the draw (spec §4): one engine serves one session,
 * and its events must be applied once each, in order.
 *
 * [now] has no default: the shared module has no platform clock, so the caller decides which
 * clock stamps [Round.startedAt] and [Round.deadlineAtMs] (the prototype used wall-clock time).
 */
class GameEngine(
    private val random: Random = Random.Default,
    private val now: () -> Long,
    private val diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    /** k in the freshness weight 1 ÷ (1 + k × times shown) of [DEFAULT_FRESHNESS_PENALTY]. */
    private val freshnessPenalty: Int = DEFAULT_FRESHNESS_PENALTY
) {
    init {
        require(freshnessPenalty >= 0) { "freshnessPenalty must not be negative: $freshnessPenalty" }
    }

    /**
     * The games of this session that showed each photo, by media id. Kept with the host's engine
     * rather than in [Session], which travels to every guest: the draw is the host's alone.
     */
    private val gamesShowing = mutableMapOf<String, Int>()

    fun reduce(state: Session, event: GameEvent): Session {
        // Leaving is handled uniformly: a player can drop in any state, and dropping may be
        // what unblocks a round that was waiting on their vote.
        if (event is GameEvent.PlayerLeft) return handlePlayerLeft(state, event.playerId)
        if (event is GameEvent.PlayerAway) return handlePlayerAway(state, event)
        if (state.state != SessionState.LOBBY) {
            if (event is GameEvent.PlayerJoined) return handlePlayerBack(state, event.player)
            if (event is GameEvent.ManifestReceived) return handlePhotosBack(state, event)
        }

        return when (state.state) {
            SessionState.LOBBY -> handleLobbyEvent(state, event)
            SessionState.IN_ROUND -> handleInRoundEvent(state, event)
            SessionState.REVEAL -> handleRevealEvent(state, event)
            SessionState.ENDED -> handleEndedEvent(state, event)
        }
    }

    /** True when [GameEvent.StartSession] would actually start the game, for UI enablement. */
    fun canStart(state: Session): Boolean = state.pickPool.isNotEmpty() && playersShortOfPhotos(state).isEmpty()

    /**
     * The players who must import more before the game can start (spec §4 and §8), in lobby order:
     * those under the mode's minimum, or everyone while nobody has imported a photo.
     */
    fun playersShortOfPhotos(state: Session): List<Player> = when (val constraint = state.mode.importConstraint) {
        NoConstraint -> if (state.pickPool.isEmpty()) state.players else emptyList()
        is MinimumPhotosConstraint ->
            state.players.filter { (state.manifestSizes[it.id] ?: 0) < constraint.minCount }
    }

    private fun handleLobbyEvent(state: Session, event: GameEvent): Session = when (event) {
        is GameEvent.PlayerJoined ->
            if (state.players.none { it.id == event.player.id }) {
                state.copy(players = state.players + event.player)
            } else {
                // Reconnect: refresh the endpoint binding rather than duplicating the player.
                state.copy(
                    players = state.players.map {
                        if (it.id == event.player.id) event.player else it
                    }
                )
            }

        is GameEvent.ManifestReceived -> if (state.players.none { it.id == event.playerId }) {
            state
        } else {
            val newOwners = state.mediaOwners.toMutableMap()
            // Drop ids already claimed by someone else so a late duplicate cannot steal ownership,
            // and keep each player within the limits (audit S10): ids of a sane length, and no
            // more photos than the largest minimum the host can set (decision D1).
            val room = (MAX_PHOTOS_PER_PLAYER - (state.manifestSizes[event.playerId] ?: 0)).coerceAtLeast(0)
            val fresh = event.mediaIds
                .filter { it.isNotBlank() && it.length <= MAX_MEDIA_ID_LENGTH && it !in newOwners }
                .distinct()
                .take(room)
            fresh.forEach { newOwners[it] = event.playerId }
            state.copy(
                pickPool = (state.pickPool + fresh).distinct(),
                mediaOwners = newOwners,
                manifestSizes = state.manifestSizes +
                    (event.playerId to ((state.manifestSizes[event.playerId] ?: 0) + fresh.size))
            )
        }

        is GameEvent.ModeChanged -> state.copy(mode = keepingTheHostsSettings(state.mode, event.mode))

        is GameEvent.MinimumPhotosChanged -> state.copy(
            mode = state.mode.copy(
                importConstraint = MinimumPhotosConstraint(event.minCount.coerceIn(MIN_PHOTOS_RANGE))
            )
        )

        is GameEvent.RoundsChanged -> state.copy(
            mode = state.mode.copy(
                sessionStructure = MultiRoundTournament(event.totalRounds.coerceIn(ROUNDS_RANGE))
            )
        )

        GameEvent.StartSession -> if (canStart(state)) startNewRound(state) else state

        else -> state
    }

    /**
     * The minimum of photos and the number of rounds the host chose survive a change of mode; a mode
     * without one of them stays without.
     */
    private fun keepingTheHostsSettings(current: GameMode, next: GameMode): GameMode {
        val minimum = (current.importConstraint as? MinimumPhotosConstraint)
            ?.takeIf { next.importConstraint is MinimumPhotosConstraint }
        val rounds = (current.sessionStructure as? MultiRoundTournament)
            ?.takeIf { next.sessionStructure is MultiRoundTournament }
        return next.copy(
            importConstraint = minimum ?: next.importConstraint,
            sessionStructure = rounds ?: next.sessionStructure
        )
    }

    private fun handleInRoundEvent(state: Session, event: GameEvent): Session = when (event) {
        is GameEvent.VoteSubmitted -> {
            val round = state.currentRound
            if (round == null || !round.isOpen) {
                state
            } else {
                // Everyone votes, the photo's owner included (spec §1). A player cannot change a
                // submitted vote (which would let them re-time a time-weighted answer), nor name
                // someone the prompt did not offer.
                // Nobody but the players of the session votes.
                val offered = round.choices.isEmpty() || event.guessedOwnerId in round.choices
                val plays = state.players.any { it.id == event.playerId }
                if (!plays || round.votes.containsKey(event.playerId) || !offered) {
                    state
                } else {
                    diagnostics.record { at -> DiagnosticEvent.VoteSubmitted(at, roundNumber = state.roundNumber) }
                    val updated = round.copy(
                        votes = round.votes + (event.playerId to Vote(event.guessedOwnerId, event.elapsedMs))
                    )
                    val withVote = state.copy(currentRound = updated)
                    if (allVotesIn(withVote)) transitionToReveal(withVote) else withVote
                }
            }
        }

        GameEvent.OpenRound -> openRound(state)

        GameEvent.TimeExpired -> if (state.currentRound?.isOpen == false) state else transitionToReveal(state)

        GameEvent.EndGame -> ended(state)

        is GameEvent.MediaUnavailable ->
            if (state.currentRound?.mediaItemId == event.mediaId) {
                skipRound(state, SkipReason.PHOTO_NEVER_ARRIVED)
            } else {
                state
            }

        else -> state
    }

    private fun handleRevealEvent(state: Session, event: GameEvent): Session = when (event) {
        GameEvent.NextRound -> startNewRound(state)
        GameEvent.EndGame -> ended(state)
        GameEvent.ReturnToLobby -> resetToLobby(state)
        else -> state
    }

    private fun handleEndedEvent(state: Session, event: GameEvent): Session = when (event) {
        GameEvent.ReturnToLobby -> resetToLobby(state)
        else -> state
    }

    private fun handlePlayerLeft(state: Session, playerId: String): Session {
        if (state.players.none { it.id == playerId }) return state

        val remaining = state.players.filter { it.id != playerId }
        // Their photos that were never shown leave the draw (audit B4, spec §3): nobody could send
        // them any more. Played ones keep their owner, for the reveal on screen.
        val unplayed = state.mediaOwners
            .filter { (mediaId, ownerId) -> ownerId == playerId && mediaId !in state.playedItemIds }
            .keys
        val withoutPlayer = state.copy(
            players = remaining,
            pickPool = state.pickPool - unplayed,
            mediaOwners = state.mediaOwners - unplayed,
            manifestSizes = state.manifestSizes - playerId,
            awayPlayerIds = state.awayPlayerIds - playerId,
            photosAwayPlayerIds = state.photosAwayPlayerIds - playerId,
            // Their vote leaves with them so the remaining-vote count stays consistent.
            currentRound = state.currentRound?.let { it.copy(votes = it.votes - playerId) }
        )
        if (withoutPlayer.state != SessionState.IN_ROUND) return withoutPlayer

        // Their photo was on screen: it may never arrive, and the round would only end on its
        // timer. The round is skipped instead, and the next photo takes its number. For a player
        // already away, a round still on screen is one whose photo the host has.
        val roundOwner = withoutPlayer.currentRound?.let { withoutPlayer.mediaOwners[it.mediaItemId] }
        if (roundOwner == playerId && playerId !in state.awayPlayerIds) return skipRound(withoutPlayer, SkipReason.OWNER_LEFT)

        // Losing the last voter must not leave the round hanging forever.
        return if (allVotesIn(withoutPlayer)) transitionToReveal(withoutPlayer) else withoutPlayer
    }

    private fun handlePlayerAway(state: Session, event: GameEvent.PlayerAway): Session {
        val playerId = event.playerId
        if (state.state == SessionState.LOBBY) return handlePlayerLeft(state, playerId)
        if (playerId in state.awayPlayerIds || state.players.none { it.id == playerId }) return state

        val away = state.copy(
            awayPlayerIds = state.awayPlayerIds + playerId,
            photosAwayPlayerIds = state.photosAwayPlayerIds + playerId
        )
        if (away.state != SessionState.IN_ROUND) return away
        val roundOwner = away.currentRound?.let { away.mediaOwners[it.mediaItemId] }
        return when {
            roundOwner == playerId && event.roundPhotoLost -> skipRound(away, SkipReason.OWNER_LEFT)
            allVotesIn(away) -> transitionToReveal(away)
            else -> away
        }
    }

    /** During a game, only its players come in: whoever dropped takes their place again (issue #236). */
    private fun handlePlayerBack(state: Session, player: Player): Session {
        if (state.players.none { it.id == player.id }) return state
        return state.copy(
            players = state.players.map { if (it.id == player.id) player else it },
            awayPlayerIds = state.awayPlayerIds - player.id
        )
    }

    /**
     * A player who came back says which photos their phone still has: those join the draw again, the
     * others leave it. New photos wait for the lobby, as for everyone.
     */
    private fun handlePhotosBack(state: Session, event: GameEvent.ManifestReceived): Session {
        val playerId = event.playerId
        if (playerId !in state.photosAwayPlayerIds || playerId in state.awayPlayerIds) return state
        val lost = state.mediaOwners
            .filter { (mediaId, ownerId) -> ownerId == playerId && mediaId !in state.playedItemIds }
            .keys - event.mediaIds.toSet()
        return state.copy(
            pickPool = state.pickPool - lost,
            mediaOwners = state.mediaOwners - lost,
            manifestSizes = state.manifestSizes + (playerId to (state.manifestSizes[playerId] ?: 0) - lost.size),
            photosAwayPlayerIds = state.photosAwayPlayerIds - playerId
        )
    }

    /**
     * Gives up the current round before its vote and draws the next photo, which takes the skipped
     * round's number. The skipped photo stays played, and the diagnostics say so (spec §8).
     */
    private fun skipRound(state: Session, reason: SkipReason): Session {
        diagnostics.record { at -> DiagnosticEvent.RoundSkipped(at, roundNumber = state.roundNumber, reason = reason) }
        return startNewRound(state.copy(roundNumber = state.roundNumber - 1))
    }

    /** Every player still there has voted, the photo's owner included. Nobody has before the opening. */
    private fun allVotesIn(state: Session): Boolean {
        val round = state.currentRound?.takeIf { it.isOpen } ?: return false
        val present = state.presentPlayerIds()
        return present.isNotEmpty() && present.all { it in round.votes }
    }

    private fun Session.presentPlayerIds(): List<String> = players.map { it.id }.filter { it !in awayPlayerIds }

    private fun resetToLobby(state: Session): Session {
        // The game's photos come up less often in the next games of the session (spec §1 and §4).
        state.playedItemIds.forEach { gamesShowing[it] = (gamesShowing[it] ?: 0) + 1 }
        return lobbyOf(state)
    }

    /**
     * The players still away leave with the game, and nobody could send the photos of those who left
     * or whose phone no longer has them: the next game must not draw them.
     */
    private fun lobbyOf(state: Session): Session {
        val players = state.players.filter { it.id !in state.awayPlayerIds }
        val withPhotos = players.map { it.id }.toSet() - state.photosAwayPlayerIds
        val owners = state.mediaOwners.filterValues { it in withPhotos }
        return emptyLobbyOf(
            state.copy(
                players = players,
                pickPool = state.pickPool.filter { it in owners },
                mediaOwners = owners,
                manifestSizes = state.manifestSizes.filterKeys { it in withPhotos },
                awayPlayerIds = emptySet(),
                photosAwayPlayerIds = emptySet()
            )
        )
    }

    private fun emptyLobbyOf(state: Session): Session = state.copy(
        state = SessionState.LOBBY,
        playedItemIds = emptySet(),
        currentRound = null,
        roundNumber = 0,
        // A new game starts from zero; carrying scores over made "Final Scores" cumulative.
        scores = emptyMap()
    )

    /**
     * Spec §1: every player's photos come up about as often, whatever they imported. The draw
     * picks a player among those with photos left, then one of their photos: with 50 and 5 photos,
     * each player owns about half of the rounds, instead of one round in eleven for the smaller
     * collection. A photo whose owner is unknown counts as its own player.
     *
     * Among the player's photos, the fresher come up more often (spec §4): see [drawFresh].
     */
    private fun drawEvenly(available: List<String>, owners: Map<String, String>): String {
        val byOwner = available.groupBy { owners[it] ?: "?$it" }.values.toList()
        val photos = byOwner[random.nextInt(byOwner.size)]
        return drawFresh(photos)
    }

    /**
     * Draws one of [photos] with the weight 1 ÷ (1 + k × games that showed it) (spec §4). When they
     * all weigh the same, as in a session's first game, the draw is the plain uniform one.
     */
    private fun drawFresh(photos: List<String>): String {
        val weights = photos.map { 1.0 / (1 + freshnessPenalty * (gamesShowing[it] ?: 0)) }
        if (weights.all { it == weights.first() }) return photos[random.nextInt(photos.size)]
        var target = random.nextDouble() * weights.sum()
        photos.forEachIndexed { i, photo ->
            target -= weights[i]
            if (target < 0) return photo
        }
        return photos.last()
    }

    /**
     * Spec §1: the vote offers at most [GameMode.voteChoices] names, the owner plus other players
     * drawn at random, shuffled so that the owner's place gives nothing away. When every player
     * fits, they are all offered in the lobby's order, and the draw takes no random number. Those who
     * dropped are not offered: their photos do not come up.
     */
    private fun drawChoices(state: Session, ownerId: String?): List<String> {
        val ids = state.presentPlayerIds()
        val limit = state.mode.voteChoices.coerceAtLeast(MIN_VOTE_CHOICES)
        if (ids.size <= limit) return ids
        val owner = listOfNotNull(ownerId?.takeIf { it in ids })
        val others = ids.filter { it != ownerId }.shuffled(random).take(limit - owner.size)
        return (owner + others).shuffled(random)
    }

    /** The scores as they stand: a round still open has given no points. */
    private fun ended(state: Session): Session = state.copy(state = SessionState.ENDED, currentRound = null)

    private fun startNewRound(state: Session): Session {
        val structure = state.mode.sessionStructure
        if (structure is MultiRoundTournament && state.roundNumber >= structure.totalRounds) return ended(state)

        val available = state.pickPool
            .filter { it !in state.playedItemIds && state.mediaOwners[it] !in state.photosAwayPlayerIds }
        if (available.isEmpty()) return ended(state)

        val nextItem = drawEvenly(available, state.mediaOwners)
        val choices = drawChoices(state, state.mediaOwners[nextItem])
        // Closed until its photo is on the phones: openRound gives it its time.
        val round = Round(
            mediaItemId = nextItem,
            votes = emptyMap(),
            revealedOwnerId = null,
            startedAt = now(),
            deadlineAtMs = null,
            choices = choices,
            isOpen = false
        )
        val next = state.copy(
            state = SessionState.IN_ROUND,
            playedItemIds = state.playedItemIds + nextItem,
            roundNumber = state.roundNumber + 1,
            currentRound = round
        )
        diagnostics.record { at -> DiagnosticEvent.RoundAdvanced(at, roundNumber = next.roundNumber) }
        return next
    }

    private fun openRound(state: Session): Session {
        val round = state.currentRound?.takeIf { !it.isOpen } ?: return state
        val startedAt = now()
        val opened = round.copy(
            isOpen = true,
            startedAt = startedAt,
            deadlineAtMs = when (val policy = state.mode.revealPolicy) {
                ImmediateReveal -> null
                is TimedReveal -> startedAt + policy.durationMs
            }
        )
        return state.copy(currentRound = opened)
    }

    private fun transitionToReveal(state: Session): Session {
        val round = state.currentRound ?: return state.copy(state = SessionState.REVEAL)
        val ownerId = state.mediaOwners[round.mediaItemId]
        val revealed = round.copy(revealedOwnerId = ownerId)

        // NoScoring must not touch the score map at all: writing zeroes made ScoreScreen
        // render a full "0 pts" leaderboard for a deliberately score-free mode.
        val rules = when (val strategy = state.mode.scoringStrategy) {
            NoScoring -> null
            is PointScoring -> strategy
        }
        if (ownerId == null || rules == null) {
            return state.copy(state = SessionState.REVEAL, currentRound = revealed)
        }

        val newScores = state.scores.toMutableMap()
        RoundScoring.points(rules, ownerId, round.votes).forEach { (playerId, points) ->
            newScores[playerId] = (newScores[playerId] ?: 0) + points
        }

        return state.copy(state = SessionState.REVEAL, currentRound = revealed, scores = newScores)
    }
}
