package com.randompic.android.ui

import com.randompic.android.R
import com.randompic.app.GameError
import com.randompic.session.ClientError
import com.randompic.session.HostError
import com.randompic.transport.TransportOperation
import org.junit.Test
import kotlin.test.assertEquals

class GameAppTest {

    @Test
    fun eachErrorHasItsMessage() {
        assertEquals(R.string.error_not_enough_players, errorMessage(GameError.Host(HostError.NotEnoughPlayers)))
        assertEquals(R.string.error_not_enough_photos, errorMessage(GameError.Host(HostError.NotEnoughPhotos(emptyList()))))
        assertEquals(R.string.error_host_lost, errorMessage(GameError.Guest(ClientError.HostLost)))
        assertEquals(R.string.error_host_silent, errorMessage(GameError.Guest(ClientError.HostSilent)))
        assertEquals(R.string.error_game_in_progress, errorMessage(GameError.Guest(ClientError.GameInProgress)))
        assertEquals(R.string.error_connection_declined, errorMessage(GameError.Guest(ClientError.ConnectionDeclined)))
        assertEquals(R.string.error_radio, errorMessage(GameError.Host(HostError.Transport(TransportOperation.START_ADVERTISING))))
        assertEquals(
            R.string.error_photo_transfer,
            errorMessage(GameError.Guest(ClientError.Transport(TransportOperation.RECEIVE_MEDIA)))
        )
        assertEquals(R.string.error_session_lost, errorMessage(GameError.SessionLost))
        assertEquals(R.string.error_sorting_unavailable, errorMessage(GameError.SortingUnavailable))
    }

    @Test
    fun aPhotoShortageNamesThePlayersWhoMustImportMore() {
        val text = errorText(GameError.Host(HostError.NotEnoughPhotos(listOf("Bob", "Carol")))) { id, args ->
            "$id:${args.joinToString("|")}"
        }

        assertEquals("${R.string.error_players_short_of_photos}:Bob, Carol", text)
    }

    @Test
    fun photosThatCouldNotBeReadAreCounted() {
        val text = errorText(GameError.PhotosUnreadable(3)) { id, args -> "$id:${args.joinToString("|")}" }

        assertEquals("${R.string.error_photos_unreadable}:3", text)
    }

    @Test
    fun anErrorWithoutNamesKeepsItsPlainMessage() {
        val text = errorText(GameError.Host(HostError.NotEnoughPlayers)) { id, args -> "$id:${args.size}" }

        assertEquals("${R.string.error_not_enough_players}:0", text)
    }

    @Test
    fun theCountdownRoundsDownAndStopsAtZero() {
        assertEquals(30, secondsUntil(deadlineAtMs = 30_000, nowMs = 0))
        assertEquals(29, secondsUntil(deadlineAtMs = 30_000, nowMs = 500))
        assertEquals(0, secondsUntil(deadlineAtMs = 30_000, nowMs = 31_000))
    }
}
