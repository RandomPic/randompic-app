package com.randompic.protocol

import com.randompic.model.GameMode
import com.randompic.model.Session
import kotlinx.serialization.Required
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Bumped whenever [NetMessage] or [Envelope] changes shape. A peer running a different version is
 * rejected rather than being allowed to corrupt the session with a partial decode.
 *
 * Changing it means updating `protocol/vectors/` in the same change (see its README).
 */
const val PROTOCOL_VERSION: Int = 7

/**
 * Wire messages. The previous `"PREFIX:comma,separated"` format could not represent nested
 * data, had no version, and silently produced a phantom `""` media id from an empty manifest.
 */
@Serializable
sealed interface NetMessage {

    /**
     * First message on any connection. The host binds [playerId] to the connection it came on, once:
     * every later message on that connection is from this player, so no other message names its sender.
     */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val playerId: String,
        val displayName: String,
        val isHost: Boolean
    ) : NetMessage

    /** Client -> host: the media ids the sender contributes to the pick pool. */
    @Serializable
    @SerialName("manifest")
    data class Manifest(val mediaIds: List<String>) : NetMessage

    /**
     * Client -> host: the sender's guess. [elapsedMs] is elapsed round time, computed by the voting device
     * so time-weighted scoring measures the player, not the link.
     */
    @Serializable
    @SerialName("vote")
    data class VoteCast(
        val guessedOwnerId: String,
        val elapsedMs: Long
    ) : NetMessage

    /**
     * Host -> each guest: the session as that guest may see it (`Session.viewFor`), without the
     * owners of the others' photos or the others' votes before the reveal. The host is
     * authoritative; clients render this and never reduce locally.
     */
    @Serializable
    @SerialName("state")
    data class StateSnapshot(val session: Session) : NetMessage

    /** Host -> everyone, so joiners and mode changes converge before the game starts. */
    @Serializable
    @SerialName("mode")
    data class ModeChanged(val mode: GameMode) : NetMessage

    /**
     * Precedes a file payload and binds it to a media id. Without this the receiver cannot tell
     * which round an arriving file belongs to and will render it over the wrong round.
     */
    @Serializable
    @SerialName("media_header")
    data class MediaHeader(
        val mediaId: String,
        val payloadId: Long
    ) : NetMessage

    /** Host -> owner: "the round needs your photo now". */
    @Serializable
    @SerialName("request_media")
    data class RequestMedia(val mediaId: String) : NetMessage

    /**
     * Client -> host: the photo of the round, [mediaId], is on the sender's phone. The host opens the
     * round once every phone has it (decision D9), and tells nobody who has it already.
     */
    @Serializable
    @SerialName("photo_ready")
    data class PhotoReady(val mediaId: String) : NetMessage

    /**
     * Host -> every guest, in the lobby only: the host offers everyone to add new photos (spec §4).
     * It says nothing more: each phone knows how many of its player's photos came up, and each
     * player is free to decline.
     */
    @Serializable
    @SerialName("renewal_offered")
    data object RenewalOffered : NetMessage

    /** Sent before dropping a peer so the far side can show a reason instead of a bare disconnect. */
    @Serializable
    @SerialName("bye")
    data class Bye(val reason: String) : NetMessage
}

/**
 * What actually travels: a [NetMessage] tagged with the sender's [protocolVersion]. The version is
 * [Required] on the wire: an envelope without one is malformed, not "current version".
 */
@Serializable
data class Envelope(
    @Required val protocolVersion: Int = PROTOCOL_VERSION,
    val message: NetMessage
)
