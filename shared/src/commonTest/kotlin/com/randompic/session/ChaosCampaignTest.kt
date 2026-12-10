package com.randompic.session

import com.randompic.game.withoutMinimum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The chaos harness itself (issue #76); the campaign of random games runs in `ChaosGamesTest`. */
class ChaosCampaignTest {

    @Test
    fun aSeedAlwaysGivesTheSameGame() {
        assertEquals(ChaosScenario.generate(42), ChaosScenario.generate(42))
        assertNotEquals(ChaosScenario.generate(42), ChaosScenario.generate(43))
    }

    @Test
    fun scenariosCoverEveryPartySizeAndIncident() {
        val scenarios = (1L..300L).map(ChaosScenario::generate)
        val actions = scenarios.flatMap { it.actions }

        assertEquals((2..8).toSet(), scenarios.map { it.playerCount }.toSet())
        assertEquals(3, scenarios.map { it.mode.name }.toSet().size, "every beta mode")
        assertTrue(scenarios.any { it.revealHoldMs == null } && scenarios.any { it.revealHoldMs != null })
        for (kind in listOf(
            ChaosAction.Vote::class, ChaosAction.NextRound::class, ChaosAction.Leave::class, ChaosAction.Cut::class,
            ChaosAction.CutDuringNextTransfer::class, ChaosAction.SetLink::class, ChaosAction.Join::class
        )) {
            assertTrue(actions.any { kind.isInstance(it) }, "some scenario has a ${kind.simpleName}")
        }
        assertTrue(scenarios.all { s -> s.actions.zipWithNext().all { (a, b) -> a.atMs <= b.atMs } }, "actions in time order")
    }

    @Test
    fun shrinkingKeepsOnlyTheActionsThatMakeTheGameFail() {
        val scenario = ChaosScenario.generate(7)
        val culprits = setOf(scenario.actions[3], scenario.actions[scenario.actions.size - 2])

        val kept = ChaosCampaign.shrink(scenario) { it.actions.containsAll(culprits) }

        assertEquals(listOf(3, scenario.actions.size - 2), kept)
    }

    @Test
    fun aFailingGameNamesItsSeedAndHowToReplayIt() {
        // An action on a guest the party does not have breaks the game: a failure to report.
        val broken = ChaosScenario.generate(7).copy(
            mode = com.randompic.game.GameModePresets.Competitive.withoutMinimum(),
            hostPhotos = 2,
            guestPhotos = listOf(1),
            lobbyGuests = 1,
            links = listOf(com.randompic.transport.fake.LinkConditions()),
            actions = listOf(ChaosAction.NextRound(0), ChaosAction.Leave(10, guest = 2))
        )

        val message = runCatching { ChaosCampaign.assertPasses(broken) }.exceptionOrNull()?.message.orEmpty()

        assertTrue("seed=7" in message, message)
        assertTrue("Minimal actions (1 of 2)" in message, message)
        assertTrue("ChaosScenario.generate(7L).keeping(listOf(1))" in message, message)
    }

    // Regression games: each bug the campaign finds gets its seed and minimal actions here.
}
