package com.randompic.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class Player(
    val id: String,
    val displayName: String,
    val deviceEndpointId: String,
    val isHost: Boolean
)

enum class MediaType {
    PHOTO, VIDEO
}

@Serializable
data class FilterSnapshot(
    val criteriaId: String
)

@Serializable
data class MediaItem(
    val id: String,
    val ownerId: String,
    val uri: String,
    val type: MediaType,
    val durationMs: Long? = null,
    val includedByFilters: FilterSnapshot
)

enum class MediaTypeToggle {
    PHOTO_ONLY, VIDEO_ONLY, BOTH
}

@Serializable
data class FilterCriteria(
    val albums: List<String> = emptyList(),
    val dateRangeStart: Long? = null,
    val dateRangeEnd: Long? = null,
    val favoritesOnly: Boolean = false,
    val mediaTypeToggle: MediaTypeToggle = MediaTypeToggle.BOTH,
    val autoExcludeDocuments: Boolean = true,
    val minDurationMs: Long? = null,
    val maxDurationMs: Long? = null
)

enum class SessionState {
    LOBBY, IN_ROUND, REVEAL, ENDED
}

// --- Game Mode composition -------------------------------------------------
// These are sealed rather than marker interfaces so that `when` over them is
// exhaustive: adding a strategy becomes a compile error at every decision site
// instead of silently falling through to a default.

@Serializable
sealed interface ScoringStrategy

@Serializable
@SerialName("scoring.none")
data object NoScoring : ScoringStrategy

/**
 * The points a round gives (spec §1). Every value is a rule of the mode, not a constant of the
 * engine, so that the scale can be tuned after playtests (issue #107); [RoundScoring] applies it.
 *
 * The default is the scale of the beta's scored modes: +1 for a right guess, the owner's included,
 * and +1 to the owner for each player who guessed someone else.
 */
@Serializable
@SerialName("scoring.points")
data class PointScoring(
    /** For a player who names the owner of the photo. */
    val correctGuess: Int = 1,
    /** For the owner who recognizes their own photo: players do not always (spec §1). */
    val ownPhotoRecognized: Int = 1,
    /** For the owner, per player other than them who named someone else. */
    val perPlayerFooled: Int = 1,
    /** On top, for the quickest right guess of the round, the owner's included; shared on a tie. */
    val firstCorrectBonus: Int = 0,
    /** On top of every right guess, the owner's included, for answering quickly; none if null. */
    val speedBonus: SpeedBonus? = null
) : ScoringStrategy

/**
 * Up to [maxPoints] more for a right guess, one fewer per [decayIntervalMs] since the round
 * started, never below zero. A [decayIntervalMs] of zero or less gives [maxPoints] to every right
 * guess.
 */
@Serializable
data class SpeedBonus(
    val maxPoints: Int,
    val decayIntervalMs: Long
)

@Serializable
sealed interface ImportConstraint

@Serializable
@SerialName("import.none")
data object NoConstraint : ImportConstraint

@Serializable
@SerialName("import.minPhotos")
data class MinimumPhotosConstraint(val minCount: Int) : ImportConstraint

/** Photos each player brings by default before a game can start (decision D1). */
const val DEFAULT_MIN_PHOTOS: Int = 50

/** The minimums the host can choose from (decision D1). */
val MIN_PHOTOS_RANGE: IntRange = 20..100

@Serializable
sealed interface SessionStructure

/** Play until the pick pool is exhausted. */
@Serializable
@SerialName("structure.single")
data object SingleSession : SessionStructure

/** Rounds in a game by default (issue #234): short enough to play several. */
const val DEFAULT_ROUNDS: Int = 10

/** The numbers of rounds the host can choose from (issue #234), in steps of [ROUNDS_STEP]. */
val ROUNDS_RANGE: IntRange = 5..20

const val ROUNDS_STEP: Int = 5

/** Play a fixed number of rounds, then end even if photos remain. */
@Serializable
@SerialName("structure.tournament")
data class MultiRoundTournament(val totalRounds: Int) : SessionStructure

/** The rounds a game of this mode plays at most, or null when it plays every photo. */
val GameMode.totalRounds: Int? get() = (sessionStructure as? MultiRoundTournament)?.totalRounds

@Serializable
sealed interface RevealPolicy

/** Reveal as soon as every connected player has voted. */
@Serializable
@SerialName("reveal.immediate")
data object ImmediateReveal : RevealPolicy

/** Reveal when everyone has voted, or when [durationMs] elapses — whichever comes first. */
@Serializable
@SerialName("reveal.timed")
data class TimedReveal(val durationMs: Long) : RevealPolicy

/** How many names the vote prompt offers by default (spec §1). */
const val DEFAULT_VOTE_CHOICES: Int = 4

/** The fewest names a vote can offer: the owner and one other. */
const val MIN_VOTE_CHOICES: Int = 2

@Serializable
data class GameMode(
    val name: String,
    val scoringStrategy: ScoringStrategy,
    val importConstraint: ImportConstraint,
    val sessionStructure: SessionStructure,
    val revealPolicy: RevealPolicy,
    /**
     * The most names the vote prompt offers, the owner's included (spec §1): fewer names leave
     * more of the screen to the photo and keep rounds quick. A rule like the others, so that it
     * can be tuned after playtests.
     */
    val voteChoices: Int = DEFAULT_VOTE_CHOICES
)

@Serializable
data class Session(
    val id: String,
    val hostId: String,
    val mode: GameMode,
    val players: List<Player>,
    val pickPool: List<String> = emptyList(), // MediaItem ids
    val mediaOwners: Map<String, String> = emptyMap(), // mediaId -> ownerId
    val manifestSizes: Map<String, Int> = emptyMap(), // playerId -> imported count
    val playedItemIds: Set<String> = emptySet(),
    val currentRound: Round? = null,
    val roundNumber: Int = 0,
    val scores: Map<String, Int> = emptyMap(),
    val state: SessionState,
    /**
     * Host only, never sent (issue #236): the players whose connection dropped during the game. They
     * keep their place and their score, and nobody waits for their vote.
     */
    @Transient
    val awayPlayerIds: Set<String> = emptySet(),
    /**
     * Host only, never sent (issue #236): the players whose photos stay out of the draw, as their
     * phone dropped and has not said since that it still has them.
     */
    @Transient
    val photosAwayPlayerIds: Set<String> = emptySet()
)

@Serializable
data class Vote(
    val guessedOwnerId: String,
    /** The time elapsed since the round started, computed by the voting device to avoid clock skew. */
    val elapsedMs: Long
)

@Serializable
data class Round(
    val mediaItemId: String,
    val votes: Map<String, Vote> = emptyMap(), // Map<playerId, Vote>
    val revealedOwnerId: String? = null,
    /** When the round was drawn; once [isOpen], when it opened. */
    val startedAt: Long,
    /** Wall-clock deadline for [TimedReveal] modes, else null. */
    val deadlineAtMs: Long? = null,
    /**
     * The player ids the vote prompt offers, the owner's always among them, the same on every
     * phone (spec §1). Empty means every player.
     */
    val choices: List<String> = emptyList(),
    /**
     * False while the photo is on its way to the phones: they all show the same waiting screen, and
     * neither the votes nor the time count yet (decision D9).
     */
    val isOpen: Boolean = true
)

@Serializable
data class ScoreEntry(
    val playerId: String,
    val points: Int
)
