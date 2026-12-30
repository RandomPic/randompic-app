package com.randompic.app.simulation

import com.randompic.game.voteOptions
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import com.randompic.session.ClientSessionController
import com.randompic.session.ClientSessionState
import com.randompic.transport.fake.FakeTransport
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A simulated player: plays a guest's part through the real [controller], as a person would tap.
 * It offers its [photos], looks for the host and asks to join, confirms the code, then votes in
 * every round it does not own, for a player drawn at random, after a delay drawn from [voteDelayMs].
 */
class SimulatedPlayer(
    private val controller: ClientSessionController,
    private val device: FakeTransport,
    private val scope: CoroutineScope,
    private val random: Random,
    private val photos: List<ByteArray>,
    private val voteDelayMs: LongRange
) {
    /** The start time of the last round this player decided to vote in. */
    private var votedRoundStart: Long? = null

    @OptIn(ExperimentalStdlibApi::class)
    fun start() {
        val media = photos.associate { bytes ->
            // Random ids, as the app gives picked photos: they say nothing about the owner.
            val mediaId = random.nextBytes(8).toHexString()
            val uri = "simulated://${device.endpointId}/$mediaId"
            device.addLocalMedia(uri, bytes)
            mediaId to uri
        }
        controller.start()
        controller.addLocalMedia(media)
        controller.startDiscovery()
        scope.launch { controller.state.collect(::react) }
    }

    private fun react(state: ClientSessionState) {
        when {
            state.phase == ClientPhase.DISCOVERING && state.discoveredEndpoints.isNotEmpty() ->
                controller.join(state.discoveredEndpoints.first().endpointId)
            state.pendingConnection != null -> controller.acceptConnection()
            state.phase == ClientPhase.JOINED -> maybeVote(state)
            else -> Unit
        }
    }

    private fun maybeVote(state: ClientSessionState) {
        val session = state.session ?: return
        val round = session.currentRound ?: return
        if (session.state != SessionState.IN_ROUND || !round.isOpen || state.hasVoted) return
        if (votedRoundStart == round.startedAt) return
        votedRoundStart = round.startedAt
        // A bot guesses among the names offered, itself included, like a player (spec §1).
        val candidates = session.voteOptions().map { it.id }
        if (candidates.isEmpty()) return
        val guess = candidates[random.nextInt(candidates.size)]
        scope.launch {
            delay(random.nextLong(voteDelayMs.first, voteDelayMs.last + 1))
            controller.submitVote(guess)
        }
    }
}
