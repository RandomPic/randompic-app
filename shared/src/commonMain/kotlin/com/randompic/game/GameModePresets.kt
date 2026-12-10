package com.randompic.game

import com.randompic.model.DEFAULT_MIN_PHOTOS
import com.randompic.model.FixedPointScoring
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoScoring
import com.randompic.model.SingleSession
import com.randompic.model.TimeWeightedScoring
import com.randompic.model.TimedReveal

/**
 * Every preset asks each player for [DEFAULT_MIN_PHOTOS] photos, which the host can change within
 * [com.randompic.model.MIN_PHOTOS_RANGE] (decision D1): a big pool keeps anyone, the owner
 * included, from guessing which of their photos will come up.
 */
object GameModePresets {

    private val defaultMinimum = MinimumPhotosConstraint(minCount = DEFAULT_MIN_PHOTOS)

    val Casual = GameMode(
        name = "Casual",
        scoringStrategy = NoScoring,
        importConstraint = defaultMinimum,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 45_000)
    )

    val Competitive = GameMode(
        name = "Competitive",
        scoringStrategy = FixedPointScoring,
        importConstraint = defaultMinimum,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 30_000)
    )

    /** Not offered in the beta (decision D7); kept so its scoring stays built and tested. */
    val Speed = GameMode(
        name = "Speed",
        scoringStrategy = TimeWeightedScoring(),
        importConstraint = defaultMinimum,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 15_000)
    )

    val Champion = GameMode(
        name = "Champion",
        scoringStrategy = FixedPointScoring,
        importConstraint = defaultMinimum,
        sessionStructure = MultiRoundTournament(totalRounds = 10),
        revealPolicy = TimedReveal(durationMs = 30_000)
    )

    /** The modes the beta menu offers, in display order (decision D7). */
    val beta: List<GameMode> = listOf(Casual, Competitive, Champion)

    /** Every preset, including those left out of the beta menu. */
    val all: List<GameMode> = listOf(Casual, Competitive, Speed, Champion)

    /** Resolves a mode by [GameMode.name]; falls back to [Competitive] for unknown names. */
    fun byName(name: String): GameMode = all.firstOrNull { it.name == name } ?: Competitive
}
