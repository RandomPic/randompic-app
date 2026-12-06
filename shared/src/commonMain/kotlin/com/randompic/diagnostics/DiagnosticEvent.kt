package com.randompic.diagnostics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One recorded diagnostic fact.
 *
 * Every field must be Int, Long, Boolean or an enum. There is deliberately no
 * String field anywhere in this hierarchy, so a filename, an album name, a
 * player name or an endpoint id has nowhere to be written. Peers are
 * identified by a per-session index assigned in join order, never by id or
 * name.
 *
 * [atMs] is milliseconds since process start, never wall-clock, so two reports
 * cannot be correlated by timestamp.
 */
@Serializable
sealed interface DiagnosticEvent {
    val atMs: Long

    @Serializable
    @SerialName("round_advanced")
    data class RoundAdvanced(
        override val atMs: Long,
        val roundNumber: Int
    ) : DiagnosticEvent

    @Serializable
    @SerialName("vote_submitted")
    data class VoteSubmitted(
        override val atMs: Long,
        val roundNumber: Int
    ) : DiagnosticEvent
}
