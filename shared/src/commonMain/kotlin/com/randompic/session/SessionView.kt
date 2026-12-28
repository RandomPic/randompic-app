package com.randompic.session

import com.randompic.model.Session
import com.randompic.model.SessionState

/**
 * What the player [playerId] may know of this session: the host sends each guest this view, never
 * the full session (audit S2).
 *
 * - [Session.mediaOwners] keeps only the player's own photos: an owner learns "this is your photo",
 *   nobody learns whose the others are. The answer arrives with the reveal, as
 *   [com.randompic.model.Round.revealedOwnerId].
 * - While a round is open, its votes keep only the player's own: the others' guesses appear once
 *   the round is revealed.
 * - The pick pool and the played ids stay with the host, which alone draws the photos. A guest
 *   has no use for them, and with eight players of a hundred photos each they would not fit in
 *   one message ([com.randompic.protocol.MAX_MESSAGE_BYTES], audit S10).
 * - So does who dropped and may come back (issue #236).
 *
 * Everything else (players, photo counts, scores, mode) is public to the table.
 */
fun Session.viewFor(playerId: String): Session {
    val round = currentRound
    return copy(
        mediaOwners = mediaOwners.filterValues { it == playerId },
        pickPool = emptyList(),
        playedItemIds = emptySet(),
        awayPlayerIds = emptySet(),
        photosAwayPlayerIds = emptySet(),
        currentRound = if (round != null && state == SessionState.IN_ROUND) {
            round.copy(votes = round.votes.filterKeys { it == playerId })
        } else {
            round
        }
    )
}
