package com.randompic.game

import com.randompic.model.FixedPointScoring
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.MultiRoundTournament
import com.randompic.model.NoConstraint
import com.randompic.model.NoScoring
import com.randompic.model.SingleSession
import com.randompic.model.TimeWeightedScoring
import com.randompic.model.TimedReveal

object GameModePresets {

    val Casual = GameMode(
        name = "Casual",
        scoringStrategy = NoScoring,
        importConstraint = NoConstraint,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 45_000)
    )

    val Competitive = GameMode(
        name = "Competitive",
        scoringStrategy = FixedPointScoring,
        importConstraint = NoConstraint,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 30_000)
    )

    /** Not offered in the beta (decision D7); kept so its scoring stays built and tested. */
    val Speed = GameMode(
        name = "Speed",
        scoringStrategy = TimeWeightedScoring(),
        importConstraint = NoConstraint,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(durationMs = 15_000)
    )

    val Champion = GameMode(
        name = "Champion",
        scoringStrategy = FixedPointScoring,
        importConstraint = MinimumPhotosConstraint(minCount = 10),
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
