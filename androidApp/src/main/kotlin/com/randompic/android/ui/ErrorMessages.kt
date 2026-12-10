package com.randompic.android.ui

import androidx.annotation.StringRes
import com.randompic.android.R
import com.randompic.android.game.GameError
import com.randompic.session.ClientError
import com.randompic.session.HostError
import com.randompic.transport.TransportOperation

/** The message the player reads for [error]. Shared code holds no text: the screens word it. */
@StringRes
fun errorMessage(error: GameError): Int = when (error) {
    is GameError.Host -> when (val e = error.error) {
        HostError.NotEnoughPlayers -> R.string.error_not_enough_players
        HostError.NotEnoughPhotos -> R.string.error_not_enough_photos
        is HostError.Transport -> transportMessage(e.operation)
    }
    is GameError.Guest -> when (val e = error.error) {
        ClientError.ConnectionDeclined -> R.string.error_connection_declined
        ClientError.HostLost -> R.string.error_host_lost
        ClientError.HostEndedSession -> R.string.error_host_ended
        ClientError.PlayerIdRejected -> R.string.error_player_rejected
        is ClientError.Transport -> transportMessage(e.operation)
    }
    GameError.SessionLost -> R.string.error_session_lost
    is GameError.GalleryShort -> R.string.error_gallery_short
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
