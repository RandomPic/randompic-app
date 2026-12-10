@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.game.GameModePresets
import com.randompic.game.withoutMinimum
import com.randompic.model.GameMode
import com.randompic.transport.fake.FakeNetwork
import com.randompic.transport.fake.FakeTransport
import com.randompic.transport.fake.LinkConditions
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle

/** A guest's phone: its fake radio and the real [ClientSessionController] the app would run. */
class SimulatedGuest(val transport: FakeTransport, val controller: ClientSessionController, val player: LocalPlayer) {
    val state: ClientSessionState get() = controller.state.value
    val id: String get() = player.id
}

/** The scope the controllers run in under test: the test's virtual time, without waiting for it to end. */
fun TestScope.controllerScope(): CoroutineScope =
    CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

/**
 * A room of phones on one [FakeNetwork]: a real [HostSessionController] already advertising, and
 * guests running real [ClientSessionController]s. Everything is seeded from [seed] and timed by the
 * test's virtual clock, so the same calls give the same party.
 */
class SimulatedParty(
    private val scope: TestScope,
    seed: Long = 5,
    val hostPlayer: LocalPlayer = LocalPlayer("host-alice", "Alice"),
    mode: GameMode = GameModePresets.Competitive.withoutMinimum(),
    linkConditions: LinkConditions = LinkConditions(),
    /** The host's automatic move to the next photo; null waits for [HostSessionController.nextRound]. */
    revealHoldMs: Long? = null
) {
    private val seeds = Random(seed)
    val network = FakeNetwork(scope, Random(seeds.nextLong()), linkConditions)
    val hostTransport: FakeTransport = network.newDevice()
    val host = HostSessionController(
        transport = hostTransport,
        scope = scope.controllerScope(),
        localPlayer = hostPlayer,
        clock = { scope.testScheduler.currentTime },
        random = Random(seeds.nextLong()),
        mode = mode,
        revealHoldMs = revealHoldMs
    ).also { it.start() }

    /** A new phone with a started controller, not yet looking for the host. */
    fun newGuest(id: String, name: String = id): SimulatedGuest =
        controllerOn(network.newDevice(), LocalPlayer(id, name))

    /** The same phone and player under a new controller, as the app does to join again. */
    fun rejoin(guest: SimulatedGuest): SimulatedGuest = controllerOn(guest.transport, guest.player)

    /** Walks [guest] through discovery, the code check on both sides and the first snapshot. */
    fun join(guest: SimulatedGuest) {
        guest.controller.startDiscovery()
        guest.controller.join(hostTransport.endpointId)
        guest.controller.acceptConnection()
        host.acceptConnection(guest.transport.endpointId)
        scope.advanceUntilIdle()
    }

    fun joinedGuest(id: String, name: String = id): SimulatedGuest = newGuest(id, name).also(::join)

    /** Imports a photo on [guest]'s phone and offers it to the game. */
    fun importPhoto(guest: SimulatedGuest, mediaId: String, bytes: ByteArray) {
        val uri = "content://${guest.id}/$mediaId"
        guest.transport.addLocalMedia(uri, bytes)
        guest.controller.addLocalMedia(mapOf(mediaId to uri))
    }

    fun importHostPhoto(mediaId: String, bytes: ByteArray) {
        val uri = "content://${hostPlayer.id}/$mediaId"
        hostTransport.addLocalMedia(uri, bytes)
        host.addLocalMedia(mapOf(mediaId to uri))
    }

    /** The bytes [guest] shows for the current round: its own file, or the one it received. */
    fun shownBytes(guest: SimulatedGuest, photos: Map<String, ByteArray>): ByteArray? =
        shownBytes(guest.id, guest.transport, guest.state.currentRoundUri, guest.state.session?.currentRound?.mediaItemId, photos)

    /** The bytes the host shows for the current round. */
    fun hostShownBytes(photos: Map<String, ByteArray>): ByteArray? {
        val state = host.state.value
        return shownBytes(hostPlayer.id, hostTransport, state.currentRoundUri, state.session.currentRound?.mediaItemId, photos)
    }

    private fun shownBytes(
        playerId: String,
        transport: FakeTransport,
        uri: String?,
        mediaId: String?,
        photos: Map<String, ByteArray>
    ): ByteArray? {
        if (uri == null) return null
        return transport.readReceivedMedia(uri) ?: photos[mediaId]?.takeIf { uri.startsWith("content://$playerId/") }
    }

    private fun controllerOn(transport: FakeTransport, player: LocalPlayer): SimulatedGuest {
        val controller = ClientSessionController(transport, scope.controllerScope(), player) { scope.testScheduler.currentTime }
        controller.start()
        return SimulatedGuest(transport, controller, player)
    }
}
