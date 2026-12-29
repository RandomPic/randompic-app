package com.randompic.game

import com.randompic.model.DEFAULT_MIN_PHOTOS
import com.randompic.model.DEFAULT_ROUNDS
import com.randompic.model.MIN_PHOTOS_RANGE
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.PointScoring
import com.randompic.model.ROUNDS_RANGE
import com.randompic.model.totalRounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
        assertNotNull(assertIs<PointScoring>(GameModePresets.Speed.scoringStrategy).speedBonus)
    }

    @Test
    fun everyPresetAsksForFiftyPhotosPerPlayer() {
        // Decision D1: 50 photos per player by default, in every mode; the host can change it.
        GameModePresets.all.forEach {
            assertEquals(MinimumPhotosConstraint(DEFAULT_MIN_PHOTOS), it.importConstraint, it.name)
        }
        assertEquals(50, DEFAULT_MIN_PHOTOS)
        assertEquals(20..100, MIN_PHOTOS_RANGE)
    }

    @Test
    fun everyPresetPlaysTenRoundsByDefault() {
        // Issue #234: with 4 players and 50 photos each, playing every photo meant 200 rounds.
        GameModePresets.all.forEach { assertEquals(10, it.totalRounds, it.name) }
        assertEquals(10, DEFAULT_ROUNDS)
        assertEquals(5..20, ROUNDS_RANGE)
    }

    @Test
    fun byNameResolvesEveryPresetAndFallsBackToCompetitive() {
        GameModePresets.all.forEach { assertEquals(it, GameModePresets.byName(it.name)) }
        assertEquals(GameModePresets.Competitive, GameModePresets.byName("Unknown"))
    }
}
