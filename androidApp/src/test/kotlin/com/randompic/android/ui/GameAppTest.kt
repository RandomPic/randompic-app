package com.randompic.android.ui

import com.randompic.android.R
import com.randompic.android.game.GameError
import com.randompic.session.ClientError
import com.randompic.session.HostError
import com.randompic.transport.TransportOperation
import org.junit.Test
import kotlin.test.assertEquals

class GameAppTest {

    @Test
    fun eachErrorHasItsMessage() {
        assertEquals(R.string.error_not_enough_players, errorMessage(GameError.Host(HostError.NotEnoughPlayers)))
        assertEquals(R.string.error_not_enough_photos, errorMessage(GameError.Host(HostError.NotEnoughPhotos)))
        assertEquals(R.string.error_host_lost, errorMessage(GameError.Guest(ClientError.HostLost)))
        assertEquals(R.string.error_connection_declined, errorMessage(GameError.Guest(ClientError.ConnectionDeclined)))
        assertEquals(R.string.error_radio, errorMessage(GameError.Host(HostError.Transport(TransportOperation.START_ADVERTISING))))
        assertEquals(
            R.string.error_photo_transfer,
            errorMessage(GameError.Guest(ClientError.Transport(TransportOperation.RECEIVE_MEDIA)))
        )
        assertEquals(R.string.error_session_lost, errorMessage(GameError.SessionLost))
    }

    @Test
    fun theCountdownRoundsDownAndStopsAtZero() {
        assertEquals(30, secondsUntil(deadlineAtMs = 30_000, nowMs = 0))
        assertEquals(29, secondsUntil(deadlineAtMs = 30_000, nowMs = 500))
        assertEquals(0, secondsUntil(deadlineAtMs = 30_000, nowMs = 31_000))
    }
}
