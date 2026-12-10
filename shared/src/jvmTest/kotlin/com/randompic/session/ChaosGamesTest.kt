package com.randompic.session

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The chaos campaign (issue #76): [ChaosCampaign] plays random games and checks their invariants.
 * 200 games by default, the same ones on every run; for a longer hunt:
 *
 *     CHAOS_GAMES=10000 CHAOS_FIRST_SEED=1000 ./gradlew :shared:jvmTest --tests '*ChaosGamesTest'
 *
 * The environment is read here, on the JVM, because the Gradle files (sensitive) pass no property
 * to the tests.
 */
class ChaosGamesTest {

    @Test
    fun randomGamesKeepEveryInvariant() {
        val first = System.getenv("CHAOS_FIRST_SEED")?.toLongOrNull() ?: 1L
        val count = System.getenv("CHAOS_GAMES")?.toLongOrNull() ?: 200L
        val outcomes = ChaosCampaign.check(first until first + count)

        // The campaign must really play: most games start, and they play rounds.
        val started = outcomes.filter { it.started }
        println("Chaos: ${outcomes.size} games, ${started.size} started, ${started.sumOf { it.roundsPlayed }} rounds")
        assertTrue(started.size >= outcomes.size / 2, "only ${started.size} of ${outcomes.size} games started")
        assertTrue(started.sumOf { it.roundsPlayed } >= started.size, "the games played rounds")
    }
}
