package com.randompic.android.ui

import androidx.annotation.StringRes
import com.randompic.android.R
import com.randompic.app.GameError
import com.randompic.session.ClientError
import com.randompic.session.HostError
import com.randompic.transport.TransportOperation

/** The message the player reads for [error]. Shared code holds no text: the screens word it. */
@StringRes
fun errorMessage(error: GameError): Int = when (error) {
    is GameError.Host -> when (val e = error.error) {
        HostError.NotEnoughPlayers -> R.string.error_not_enough_players
        is HostError.NotEnoughPhotos -> R.string.error_not_enough_photos
        is HostError.Transport -> transportMessage(e.operation)
    }
    is GameError.Guest -> when (val e = error.error) {
        ClientError.ConnectionDeclined -> R.string.error_connection_declined
        ClientError.HostLost -> R.string.error_host_lost
        ClientError.HostEndedSession -> R.string.error_host_ended
        ClientError.GameInProgress -> R.string.error_game_in_progress
        ClientError.PlayerIdRejected -> R.string.error_player_rejected
        ClientError.HostSilent -> R.string.error_host_silent
        is ClientError.Transport -> transportMessage(e.operation)
    }
    GameError.SessionLost -> R.string.error_session_lost
    is GameError.GalleryShort -> R.string.error_gallery_short
    is GameError.PhotosUnreadable -> R.string.error_photos_unreadable
    GameError.SortingUnavailable -> R.string.error_sorting_unavailable
}

/**
 * The text of [error], from [getString] (`Resources.getString(id, *args)` in the app). A photo
 * shortage names the players who must import more (spec §4), so nobody has to guess who. Photos
 * that could not be read are counted.
 */
fun errorText(error: GameError, getString: (resId: Int, args: Array<out Any>) -> String): String {
    val short = ((error as? GameError.Host)?.error as? HostError.NotEnoughPhotos)?.playerNames.orEmpty()
    return when {
        short.isNotEmpty() -> getString(R.string.error_players_short_of_photos, arrayOf(short.joinToString(", ")))
        error is GameError.PhotosUnreadable -> getString(errorMessage(error), arrayOf(error.count))
        else -> getString(errorMessage(error), emptyArray())
    }
}

@StringRes
private fun transportMessage(operation: TransportOperation): Int = when (operation) {
    TransportOperation.START_ADVERTISING,
    TransportOperation.START_DISCOVERY -> R.string.error_radio
    TransportOperation.REQUEST_CONNECTION,
    TransportOperation.ACCEPT_CONNECTION,
    TransportOperation.REJECT_CONNECTION,
    TransportOperation.CONNECT -> R.string.error_connection
    TransportOperation.SEND,
    TransportOperation.BROADCAST -> R.string.error_send
    TransportOperation.SEND_MEDIA,
    TransportOperation.RECEIVE_MEDIA -> R.string.error_photo_transfer
}
