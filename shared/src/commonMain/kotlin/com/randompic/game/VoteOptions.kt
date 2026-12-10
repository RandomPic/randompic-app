package com.randompic.game

import com.randompic.model.Player
import com.randompic.model.Session

/**
 * The players the vote prompt shows for the current round, in the round's order (spec §1): its
 * [com.randompic.model.Round.choices] still in the game, or every player when the round offers
 * them all.
 */
fun Session.voteOptions(): List<Player> {
    val choices = currentRound?.choices.orEmpty()
    if (choices.isEmpty()) return players
    val byId = players.associateBy { it.id }
    return choices.mapNotNull { byId[it] }
}
