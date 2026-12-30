package com.randompic.game

import com.randompic.model.NoScoring
import com.randompic.model.Player
import com.randompic.model.PointScoring
import com.randompic.model.Session

/** How a player did in a round: they named the owner of the photo, someone else, or no one in time. */
enum class RoundAnswer { RIGHT, WRONG, NONE }

/** A line of the ranking. Players with as many points share their [rank], and the next one is skipped. */
data class RankedPlayer(
    val playerId: String,
    val name: String,
    val rank: Int,
    val points: Int,
    /** The part of [points] that the round on screen gave. */
    val earned: Int
)

/** What the result of a round tells one player (spec §1, issue #238). */
data class RoundResult(
    val answer: RoundAnswer,
    /** The points the round gave this player; null in a mode that keeps no score. */
    val earned: Int?,
    /** Everyone, best first; empty in a mode that keeps no score. */
    val ranking: List<RankedPlayer>
)

/**
 * The points the revealed round gave each player, those who earned none left out; null in a mode
 * that keeps no score, or before the reveal. The engine adds these to the scores and the screens
 * show them, so both follow the same rules.
 */
internal fun Session.roundPoints(): Map<String, Int>? {
    val round = currentRound ?: return null
    val ownerId = round.revealedOwnerId ?: return null
    return when (val rules = mode.scoringStrategy) {
        NoScoring -> null
        is PointScoring -> RoundScoring.points(rules, ownerId, round.votes)
    }
}

/** The revealed round as [playerId] sees it; null before the reveal. */
fun Session.roundResultFor(playerId: String): RoundResult? {
    val round = currentRound ?: return null
    val ownerId = round.revealedOwnerId ?: return null
    val points = roundPoints()
    return RoundResult(
        answer = when (round.votes[playerId]?.guessedOwnerId) {
            null -> RoundAnswer.NONE
            ownerId -> RoundAnswer.RIGHT
            else -> RoundAnswer.WRONG
        },
        earned = points?.let { it[playerId] ?: 0 },
        ranking = points?.let { ranking(players, scores, it) }.orEmpty()
    )
}

/** [players] by their [scores], best first, in their own order between equals. */
fun ranking(players: List<Player>, scores: Map<String, Int>, earned: Map<String, Int> = emptyMap()): List<RankedPlayer> {
    val best = players.sortedByDescending { scores[it.id] ?: 0 }
    return best.map { player ->
        val points = scores[player.id] ?: 0
        RankedPlayer(
            playerId = player.id,
            name = player.displayName,
            rank = best.indexOfFirst { (scores[it.id] ?: 0) == points } + 1,
            points = points,
            earned = earned[player.id] ?: 0
        )
    }
}
