package com.randompic.game

import com.randompic.model.PointScoring
import com.randompic.model.SpeedBonus
import com.randompic.model.Vote
import kotlin.test.Test
import kotlin.test.assertEquals

/** One test per rule of [PointScoring] (issue #107), and the scales the presets must keep. */
class RoundScoringTest {

    private val owner = "owner"

    private fun votes(vararg votes: Pair<String, Pair<String, Long>>): Map<String, Vote> =
        votes.associate { (player, vote) -> player to Vote(guessedOwnerId = vote.first, elapsedMs = vote.second) }

    @Test
    fun aRightGuessEarnsTheCorrectGuessPoints() {
        val cast = votes("a" to (owner to 1_000L), "b" to (owner to 2_000L))
        assertEquals(mapOf("a" to 3, "b" to 3), RoundScoring.points(PointScoring(correctGuess = 3), owner, cast))
    }

    @Test
    fun theOwnerWhoRecognizesTheirPhotoEarnsItsOwnPoints() {
        val cast = votes(owner to (owner to 1_000L), "a" to (owner to 2_000L))
        val rules = PointScoring(correctGuess = 1, ownPhotoRecognized = 4)
        assertEquals(mapOf(owner to 4, "a" to 1), RoundScoring.points(rules, owner, cast))
    }

    @Test
    fun theOwnerEarnsPointsPerPlayerFooled() {
        val cast = votes("a" to ("b" to 1_000L), "b" to ("a" to 2_000L), "c" to (owner to 3_000L))
        val points = RoundScoring.points(PointScoring(perPlayerFooled = 2), owner, cast)
        assertEquals(mapOf("c" to 1, owner to 4), points)
    }

    @Test
    fun theOwnersOwnWrongGuessAndMissingVotesFoolNoOne() {
        val cast = votes(owner to ("a" to 1_000L), "a" to (owner to 2_000L))
        assertEquals(mapOf("a" to 1), RoundScoring.points(PointScoring(), owner, cast))
    }

    @Test
    fun theQuickestRightGuessEarnsTheFirstBonus() {
        val cast = votes("slow" to (owner to 5_000L), "wrong" to ("slow" to 100L), "quick" to (owner to 900L))
        val points = RoundScoring.points(PointScoring(firstCorrectBonus = 2), owner, cast)
        assertEquals(mapOf("slow" to 1, "quick" to 3, owner to 1), points)
    }

    @Test
    fun aTieForTheQuickestShareTheFirstBonus() {
        val cast = votes("a" to (owner to 900L), "b" to (owner to 900L), "c" to (owner to 901L))
        val points = RoundScoring.points(PointScoring(firstCorrectBonus = 2), owner, cast)
        assertEquals(mapOf("a" to 3, "b" to 3, "c" to 1), points)
    }

    @Test
    fun theOwnerCanBeTheQuickest() {
        val cast = votes("a" to (owner to 900L), owner to (owner to 300L))
        val points = RoundScoring.points(PointScoring(firstCorrectBonus = 2), owner, cast)
        assertEquals(mapOf("a" to 1, owner to 3), points)
    }

    @Test
    fun theSpeedBonusLosesAPointPerIntervalAndStopsAtZero() {
        val rules = PointScoring(speedBonus = SpeedBonus(maxPoints = 3, decayIntervalMs = 1_000))
        val cast = votes(
            "now" to (owner to 0L),
            "under1s" to (owner to 999L),
            "at1s" to (owner to 1_000L),
            "at2.5s" to (owner to 2_500L),
            "late" to (owner to 60_000L),
            "skewed" to (owner to -400L)
        )
        val points = RoundScoring.points(rules, owner, cast)
        assertEquals(
            mapOf("now" to 4, "under1s" to 4, "at1s" to 3, "at2.5s" to 2, "late" to 1, "skewed" to 4),
            points
        )
    }

    @Test
    fun theSpeedBonusCountsForTheOwnersRightGuessToo() {
        val rules = PointScoring(speedBonus = SpeedBonus(maxPoints = 4, decayIntervalMs = 2_000))
        val cast = votes(owner to (owner to 2_500L))
        assertEquals(mapOf(owner to 1 + 3), RoundScoring.points(rules, owner, cast))
    }

    @Test
    fun aSpeedBonusWithoutIntervalIsWholeForEveryone() {
        val rules = PointScoring(speedBonus = SpeedBonus(maxPoints = 2, decayIntervalMs = 0))
        val cast = votes("a" to (owner to 50_000L))
        assertEquals(mapOf("a" to 3), RoundScoring.points(rules, owner, cast))
    }

    @Test
    fun playersWhoEarnNothingAreLeftOut() {
        val cast = votes("a" to ("b" to 1_000L), "b" to (owner to 2_000L))
        val rules = PointScoring(correctGuess = 0, perPlayerFooled = 0)
        assertEquals(emptyMap(), RoundScoring.points(rules, owner, cast))
    }

    @Test
    fun theOrderIsTheVotesOrderWithTheFooledPointsLast() {
        val cast = votes("c" to (owner to 3_000L), owner to (owner to 1_000L), "a" to ("c" to 2_000L))
        val points = RoundScoring.points(PointScoring(), owner, cast)
        assertEquals(listOf("c", owner), points.keys.toList())
        assertEquals(2, points[owner], "1 for recognizing the photo, 1 for fooling a")
    }

    @Test
    fun theBetaScaleIsOnePointPerRightGuessAndPerPlayerFooled() {
        // The scale of Competitive and Champion before issue #107, which must not change.
        listOf(GameModePresets.Competitive, GameModePresets.Champion).forEach { mode ->
            val rules = mode.scoringStrategy as PointScoring
            val cast = votes(
                owner to (owner to 4_000L),
                "a" to (owner to 100L),
                "b" to ("a" to 200L),
                "c" to ("a" to 300L)
            )
            assertEquals(mapOf(owner to 1 + 2, "a" to 1), RoundScoring.points(rules, owner, cast), mode.name)
        }
    }

    @Test
    fun speedKeepsItsTimeWeightedScale() {
        // Before issue #107: max(5 - elapsed / 2 s, 1) per right guess, +1 per player fooled.
        val rules = GameModePresets.Speed.scoringStrategy as PointScoring
        (0L..14_000L step 250).forEach { elapsed ->
            val cast = votes("a" to (owner to elapsed), owner to (owner to elapsed), "b" to ("a" to 0L))
            val expected = maxOf(5 - (elapsed / 2_000).toInt(), 1)
            assertEquals(
                mapOf("a" to expected, owner to expected + 1),
                RoundScoring.points(rules, owner, cast),
                "after $elapsed ms"
            )
        }
    }
}
