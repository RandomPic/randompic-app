package com.randompic.session

import com.randompic.model.GameMode
import kotlinx.coroutines.flow.StateFlow

/**
 * What the screens may ask of the host's session. [HostSessionController] is the real one; the
 * apps' view models only see this interface, so their tests can use a fake (issue #18).
 */
interface HostSession {
    val state: StateFlow<HostSessionState>

    fun start()
    fun close()
    fun acceptConnection(endpointId: String)
    fun rejectConnection(endpointId: String)
    fun addLocalMedia(media: Map<String, String>)
    fun changeMode(mode: GameMode)

    /** Sets the photos each player must bring, within [com.randompic.model.MIN_PHOTOS_RANGE]. */
    fun changeMinimumPhotos(minCount: Int)

    /** Sets the rounds of the next game, within [com.randompic.model.ROUNDS_RANGE]. */
    fun changeRounds(totalRounds: Int)
    fun canStart(): Boolean
    fun startGame()
    fun submitVote(guessedOwnerId: String)
    fun nextRound()
    fun returnToLobby()

    /** Ends the game now: everyone goes to the scores, and the session stays open (issue #234). */
    fun endGame()

    /** Offers every player, the host included, to add new photos; once between two games (spec §4). */
    fun offerRenewal()
    fun dismissError()
}

/** What the screens may ask of a guest's session. [ClientSessionController] is the real one. */
interface ClientSession {
    val state: StateFlow<ClientSessionState>

    fun start()
    fun leave()
    fun startDiscovery()
    fun cancelDiscovery()
    fun join(endpointId: String)
    fun acceptConnection()
    fun rejectConnection()
    fun addLocalMedia(media: Map<String, String>)
    fun submitVote(guessedOwnerId: String)
    fun dismissError()
}
