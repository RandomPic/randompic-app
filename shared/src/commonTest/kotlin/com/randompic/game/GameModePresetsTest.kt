package com.randompic.game

import com.randompic.model.TimeWeightedScoring
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GameModePresetsTest {

    @Test
    fun betaMenuOffersCasualCompetitiveAndChampionInThatOrder() {
        assertEquals(
            listOf("Casual", "Competitive", "Champion"),
            GameModePresets.beta.map { it.name }
        )
    }

    @Test
    fun speedIsOutOfTheBetaMenuButKeptInTheCode() {
        // Decision D7: Speed is not offered in the beta, but its time-weighted scoring stays.
        assertFalse(GameModePresets.Speed in GameModePresets.beta)
        assertTrue(GameModePresets.Speed in GameModePresets.all)
        assertIs<TimeWeightedScoring>(GameModePresets.Speed.scoringStrategy)
    }

    @Test
    fun byNameResolvesEveryPresetAndFallsBackToCompetitive() {
        GameModePresets.all.forEach { assertEquals(it, GameModePresets.byName(it.name)) }
        assertEquals(GameModePresets.Competitive, GameModePresets.byName("Unknown"))
    }
}
