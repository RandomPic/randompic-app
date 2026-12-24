package com.randompic.diagnostics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Role { HOST, CLIENT }

@Serializable
enum class ModeKind { CASUAL, COMPETITIVE, SPEED, CHAMPION, UNKNOWN }

@Serializable
enum class DisconnectReason { PEER_LEFT, TIMEOUT, TRANSPORT_ERROR, REJECTED, UNKNOWN }

@Serializable
enum class TransferFailure { TIMEOUT, IO_ERROR, MISSING_HEADER, CANCELLED, UNKNOWN }

@Serializable
enum class PermissionKind {
    NEARBY_WIFI_DEVICES,
    BLUETOOTH_SCAN,
    BLUETOOTH_ADVERTISE,
    BLUETOOTH_CONNECT,
    FINE_LOCATION,
    MEDIA_PICKER,

    /** Every photo of the gallery (decision D1), on both platforms. */
    PHOTO_LIBRARY,

    /** Only the photos the player chose to share: Android 14 and later, and iOS. */
    PHOTO_LIBRARY_PARTIAL,

    /** iOS, which has one Bluetooth permission. */
    BLUETOOTH
}

@Serializable
enum class SessionStateKind { LOBBY, IN_ROUND, REVEAL, ENDED }

@Serializable
enum class SkipReason { PHOTO_NEVER_ARRIVED, OWNER_LEFT }

/**
 * One recorded diagnostic fact.
 *
 * Every field must be Int, Long, Boolean or an enum, which DiagnosticEventAllowListTest enforces.
 * There is deliberately no String field anywhere in this hierarchy, so a filename, an album name,
 * a player name or an endpoint id has nowhere to be written. Peers are identified by [peerIndex],
 * a per-session number assigned in join order, never by id or name.
 *
 * [atMs] is milliseconds since process start, never wall-clock, so two reports cannot be
 * correlated by timestamp.
 */
@Serializable
sealed interface DiagnosticEvent {
    val atMs: Long

    /** A game's first round, on this phone. */
    @Serializable
    @SerialName("session_started")
    data class SessionStarted(
        override val atMs: Long,
        val role: Role,
        val mode: ModeKind
    ) : DiagnosticEvent

    /** The game's end, or this phone leaving it. */
    @Serializable
    @SerialName("session_ended")
    data class SessionEnded(
        override val atMs: Long,
        val roundsPlayed: Int
    ) : DiagnosticEvent

    @Serializable
    @SerialName("peer_connected")
    data class PeerConnected(
        override val atMs: Long,
        val peerIndex: Int
    ) : DiagnosticEvent

    @Serializable
    @SerialName("peer_disconnected")
    data class PeerDisconnected(
        override val atMs: Long,
        val peerIndex: Int,
        val reason: DisconnectReason
    ) : DiagnosticEvent

    @Serializable
    @SerialName("manifest_received")
    data class ManifestReceived(
        override val atMs: Long,
        val peerIndex: Int,
        val itemCount: Int
    ) : DiagnosticEvent

    @Serializable
    @SerialName("media_transfer_started")
    data class MediaTransferStarted(
        override val atMs: Long,
        val peerIndex: Int,
        val sizeBytes: Long
    ) : DiagnosticEvent

    @Serializable
    @SerialName("media_transfer_completed")
    data class MediaTransferCompleted(
        override val atMs: Long,
        val peerIndex: Int,
        val sizeBytes: Long,
        val durationMs: Long
    ) : DiagnosticEvent

    @Serializable
    @SerialName("media_transfer_failed")
    data class MediaTransferFailed(
        override val atMs: Long,
        val peerIndex: Int,
        val sizeBytes: Long,
        val reason: TransferFailure
    ) : DiagnosticEvent

    @Serializable
    @SerialName("media_filter_run")
    data class MediaFilterRun(
        override val atMs: Long,
        val inputCount: Int,
        val outputCount: Int,
        val excludedByMl: Int
    ) : DiagnosticEvent

    /** This phone cannot sort photos (issue #36): the import keeps them all. */
    @Serializable
    @SerialName("classifier_unavailable")
    data class ClassifierUnavailable(
        override val atMs: Long
    ) : DiagnosticEvent

    @Serializable
    @SerialName("round_advanced")
    data class RoundAdvanced(
        override val atMs: Long,
        val roundNumber: Int
    ) : DiagnosticEvent

    /** A round given up before its vote (spec §8), so its photo is not silently lost from the count. */
    @Serializable
    @SerialName("round_skipped")
    data class RoundSkipped(
        override val atMs: Long,
        val roundNumber: Int,
        val reason: SkipReason
    ) : DiagnosticEvent

    @Serializable
    @SerialName("vote_submitted")
    data class VoteSubmitted(
        override val atMs: Long,
        val roundNumber: Int
    ) : DiagnosticEvent

    @Serializable
    @SerialName("permission_result")
    data class PermissionResult(
        override val atMs: Long,
        val kind: PermissionKind,
        val granted: Boolean
    ) : DiagnosticEvent
}
