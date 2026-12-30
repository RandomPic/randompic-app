package com.randompic.game

import com.randompic.model.Session
import kotlin.random.Random

/**
 * A [GameEngine] whose rounds open as soon as they are drawn, as when every phone already has the
 * photo: for the tests of what follows the opening (votes, timer, points).
 */
class OpeningEngine(random: Random, now: () -> Long, freshnessPenalty: Int = DEFAULT_FRESHNESS_PENALTY) {
    private val engine = GameEngine(random = random, now = now, freshnessPenalty = freshnessPenalty)

    fun reduce(state: Session, event: GameEvent): Session = engine.reduce(state, event).let {
        if (it.currentRound?.isOpen == false) engine.reduce(it, GameEvent.OpenRound) else it
    }

    fun canStart(state: Session) = engine.canStart(state)

    fun playersShortOfPhotos(state: Session) = engine.playersShortOfPhotos(state)
}
