package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.TimedReveal
import com.randompic.transport.fake.LinkConditions
import kotlin.random.Random

/**
 * One thing that happens to a game in a [ChaosScenario], at [atMs] after the game started. Players
 * are numbered as in [ChaosScenario.guestPhotos]: 0 is the host, guest `n` is player `n`.
 */
sealed interface ChaosAction {
    val atMs: Long

    /** [voter] votes for the player at [guess] (modulo the players still in the game). */
    data class Vote(override val atMs: Long, val voter: Int, val guess: Int) : ChaosAction

    /** The host taps "Next round", if a result is on screen. */
    data class NextRound(override val atMs: Long) : ChaosAction

    /** [guest] leaves the game from its phone. */
    data class Leave(override val atMs: Long, val guest: Int) : ChaosAction

    /** [guest] walks out of range: its link to the host drops. */
    data class Cut(override val atMs: Long, val guest: Int) : ChaosAction

    /** The next file between the host and [guest] (either way) cuts their link at [progress]. */
    data class CutDuringNextTransfer(override val atMs: Long, val guest: Int, val toHost: Boolean, val progress: Double) : ChaosAction

    /** [guest]'s link changes: a wall, a microwave, or a step closer. */
    data class SetLink(override val atMs: Long, val guest: Int, val latencyMs: Long, val bytesPerSecond: Long) : ChaosAction

    /** [guest], gone or never there, tries to join the game already running. */
    data class Join(override val atMs: Long, val guest: Int) : ChaosAction
}

/**
 * A whole chaotic game drawn from [seed] (issue #76): the party, the photos, the links, and every
 * vote, departure, cut and late arrival, in time order. Everything is plain data, so a failing
 * game can be replayed with fewer actions ([keeping]) to find the few that matter.
 */
data class ChaosScenario(
    val seed: Long,
    val mode: GameMode,
    /** The host's automatic move to the next photo, or null when only the host's taps move on. */
    val revealHoldMs: Long?,
    val hostPhotos: Int,
    /** Photos of each guest; guest `n` is at index `n - 1`. */
    val guestPhotos: List<Int>,
    /** Guests who join in the lobby; the others only try to join once the game runs. */
    val lobbyGuests: Int,
    val links: List<LinkConditions>,
    val actions: List<ChaosAction>
) {
    val guestCount: Int get() = guestPhotos.size
    val playerCount: Int get() = guestCount + 1

    /** The same game with only the actions at [indexes] (of this scenario's [actions]). */
    fun keeping(indexes: List<Int>): ChaosScenario = copy(actions = indexes.map { actions[it] })

    /** One line per fact, for a failure message. */
    fun describe(): String = buildString {
        append("seed=$seed, mode=${mode.name}, revealHoldMs=$revealHoldMs, hostPhotos=$hostPhotos, ")
        append("guestPhotos=$guestPhotos, lobbyGuests=$lobbyGuests")
    }

    companion object {
        /** The game [seed] stands for: always the same one. */
        fun generate(seed: Long): ChaosScenario {
            val random = Random(seed)
            // A few photos each keep games short: the minimum of 50 becomes none, or a small one
            // that some players miss, so that starting can also be refused.
            val beta = GameModePresets.beta[random.nextInt(GameModePresets.beta.size)]
            val mode = if (random.nextInt(5) == 0) {
                beta.copy(importConstraint = MinimumPhotosConstraint(random.nextInt(1, 4)))
            } else {
                beta.withoutMinimum()
            }
            val players = random.nextInt(2, 9)
            val guests = players - 1
            val hostPhotos = random.nextInt(0, 4)
            val guestPhotos = List(guests) { random.nextInt(0, 5) }
            val lobbyGuests = guests - (if (guests > 1 && random.nextInt(4) == 0) random.nextInt(1, minOf(3, guests)) else 0)
            val links = List(guests) { randomLink(random) }
            val revealHoldMs = if (random.nextBoolean()) DEFAULT_REVEAL_HOLD_MS else null

            val roundMs = (mode.revealPolicy as TimedReveal).durationMs + (revealHoldMs ?: 3_000)
            val rounds = hostPhotos + guestPhotos.sum()
            val spanMs = maxOf(roundMs, rounds * roundMs)
            val actions = buildList {
                repeat(rounds * players) { add(ChaosAction.Vote(at(random, spanMs), random.nextInt(players), random.nextInt(players))) }
                if (revealHoldMs == null) repeat(rounds) { add(ChaosAction.NextRound(at(random, spanMs))) }
                for (guest in 1..guests) {
                    val time = at(random, spanMs)
                    when (random.nextInt(12)) {
                        0 -> add(ChaosAction.Leave(time, guest))
                        1 -> add(ChaosAction.Cut(time, guest))
                        2 -> add(ChaosAction.CutDuringNextTransfer(time, guest, random.nextBoolean(), random.nextDouble(0.0, 0.99)))
                        3, 4 -> add(ChaosAction.SetLink(time, guest, random.nextLong(5, 400), random.nextLong(1_000, 1_000_000)))
                    }
                    if (guest > lobbyGuests || random.nextInt(10) == 0) add(ChaosAction.Join(at(random, spanMs), guest))
                }
            }.sortedBy { it.atMs }
            return ChaosScenario(seed, mode, revealHoldMs, hostPhotos, guestPhotos, lobbyGuests, links, actions)
        }

        private fun at(random: Random, spanMs: Long) = random.nextLong(0, spanMs)

        private fun randomLink(random: Random) = LinkConditions(
            latencyMs = random.nextLong(5, 250),
            bytesPerSecond = random.nextLong(2_000, 1_000_000)
        )
    }
}
