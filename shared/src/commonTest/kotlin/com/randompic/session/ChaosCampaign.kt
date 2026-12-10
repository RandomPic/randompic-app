package com.randompic.session

import kotlinx.coroutines.test.runTest

/**
 * Runs [ChaosGame]s and, when one fails, finds the fewest of its actions that still make it fail
 * (issue #76), so that the failure can be read, replayed and turned into a regression test.
 */
object ChaosCampaign {

    /** Plays [scenario] in a fresh test scope: what it went through, or what failed. */
    fun play(scenario: ChaosScenario): Result<ChaosOutcome> {
        var outcome: ChaosOutcome? = null
        return try {
            runTest { outcome = ChaosGame(this, scenario).play() }
            Result.success(checkNotNull(outcome))
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
    }

    fun failureOf(scenario: ChaosScenario): Throwable? = play(scenario).exceptionOrNull()

    /** Plays the games of [seeds]; throws on the first failure, with its seed and minimal actions. */
    fun check(seeds: LongRange): List<ChaosOutcome> = seeds.map { assertPasses(ChaosScenario.generate(it)) }

    /** Plays [scenario]; on failure throws an [AssertionError] saying how to replay it. */
    fun assertPasses(scenario: ChaosScenario): ChaosOutcome {
        val failure = play(scenario).fold(onSuccess = { return it }, onFailure = { it })
        val kept = shrink(scenario)
        val minimal = scenario.keeping(kept)
        val cause = failureOf(minimal) ?: failure
        throw AssertionError(
            buildString {
                appendLine("Chaos game failed: ${cause.message}")
                appendLine("Scenario: ${scenario.describe()}")
                appendLine("Minimal actions (${kept.size} of ${scenario.actions.size}):")
                kept.forEach { appendLine("  [$it] ${scenario.actions[it]}") }
                append("Replay: ChaosCampaign.assertPasses(ChaosScenario.generate(${scenario.seed}L).keeping(listOf(${kept.joinToString()})))")
            },
            cause
        )
    }

    /**
     * The indexes of the actions to keep: drops chunks of actions, then single ones, as long as the
     * game still [fails]. Each try replays the whole game, which is deterministic for a scenario.
     */
    fun shrink(scenario: ChaosScenario, fails: (ChaosScenario) -> Boolean = { failureOf(it) != null }): List<Int> {
        var kept = scenario.actions.indices.toList()
        var chunk = maxOf(1, kept.size / 2)
        while (true) {
            var removedAny = false
            var start = 0
            while (start < kept.size) {
                val candidate = kept.take(start) + kept.drop(start + chunk)
                if (fails(scenario.keeping(candidate))) {
                    kept = candidate
                    removedAny = true
                } else {
                    start += chunk
                }
            }
            if (chunk == 1 && !removedAny) return kept
            if (!removedAny) chunk = maxOf(1, chunk / 2)
        }
    }
}
