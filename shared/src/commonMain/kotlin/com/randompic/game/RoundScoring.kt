package com.randompic.game

import com.randompic.model.PointScoring
import com.randompic.model.Vote

/**
 * The points of one round, apart from the rest of the engine (issue #107): the scale lives in
 * [PointScoring], so that changing a rule after playtests changes a mode, not this code.
 */
object RoundScoring {

    /**
     * The points each player earns in a round whose photo belongs to [ownerId], from the [votes]
     * cast (player id to vote). Players who earn nothing are left out. The order is the votes'
     * order, the owner's fooled-player points last, so that the score map grows as it always has.
     *
     * The owner votes like anyone (spec §1): their right guess earns [PointScoring.ownPhotoRecognized],
     * and their wrong one fools no one. A player who did not vote fools no one either.
     */
    fun points(rules: PointScoring, ownerId: String, votes: Map<String, Vote>): Map<String, Int> {
        val right = votes.filterValues { it.guessedOwnerId == ownerId }
        val quickest = right.values.minOfOrNull { it.elapsedMs.coerceAtLeast(0) }
        val earned = LinkedHashMap<String, Int>()
        right.forEach { (playerId, vote) ->
            val elapsed = vote.elapsedMs.coerceAtLeast(0)
            var points = if (playerId == ownerId) rules.ownPhotoRecognized else rules.correctGuess
            points += speedPoints(rules, elapsed)
            if (elapsed == quickest) points += rules.firstCorrectBonus
            earned.add(playerId, points)
        }
        val fooled = votes.count { (playerId, vote) -> playerId != ownerId && vote.guessedOwnerId != ownerId }
        earned.add(ownerId, fooled * rules.perPlayerFooled)
        return earned
    }

    private fun speedPoints(rules: PointScoring, elapsedMs: Long): Int {
        val bonus = rules.speedBonus ?: return 0
        val lost = if (bonus.decayIntervalMs > 0) elapsedMs / bonus.decayIntervalMs else 0
        return (bonus.maxPoints - lost).coerceAtLeast(0).toInt()
    }

    private fun LinkedHashMap<String, Int>.add(playerId: String, points: Int) {
        if (points != 0) this[playerId] = (this[playerId] ?: 0) + points
    }
}
