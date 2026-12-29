package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.app.RenewalOffer
import com.randompic.app.Role
import com.randompic.app.SessionFactory
import com.randompic.game.GameModePresets
import com.randompic.model.NoConstraint
import com.randompic.model.SessionState
import com.randompic.session.ClientSession
import com.randompic.session.ClientSessionController
import com.randompic.session.HostSession
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import com.randompic.transport.fake.FakeNetwork
import com.randompic.transport.fake.FakeTransport
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Test

/**
 * Two phones play a whole game through their view models, with the real session controllers on
 * the fake network of `shared/`: what the screens would show and send, tap by tap.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelPartyTest {

    private val stores = mutableListOf<ViewModelStore>()

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        Dispatchers.resetMain()
    }

    /**
     * The app's sessions on one fake phone. The game asks for no minimum of photos (decision D1
     * asks 50 per player): one photo each is enough to play it through the screens.
     */
    private class FakeNetworkSessions(private val device: FakeTransport, private val clock: () -> Long) : SessionFactory {
        override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession =
            HostSessionController(device, scope, player, clock, mode = GameModePresets.Competitive.copy(importConstraint = NoConstraint))

        override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession =
            ClientSessionController(device, scope, player, clock = clock)

        override fun release() = Unit
    }

    private fun TestScope.phone(id: String, name: String, device: FakeTransport): GameViewModel {
        val store = ViewModelStore().also { stores += it }
        val sessions = FakeNetworkSessions(device) { testScheduler.currentTime }
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(id, name), sessions, FakeMediaPreparer(passThrough = true)) } }
        return ViewModelProvider.create(store, factory)[GameViewModel::class]
    }

    /** Lets every message in flight arrive, well before any round timer. */
    private fun TestScope.settle() {
        advanceTimeBy(500)
        runCurrent()
    }

    @Test
    fun aHostAndAGuestPlayAWholeGameFromTheirScreens() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val network = FakeNetwork(backgroundScope)
        val aliceDevice = network.newDevice().apply { addLocalMedia("content://alice/1", ByteArray(100) { 1 }) }
        val bobDevice = network.newDevice().apply { addLocalMedia("content://bob/1", ByteArray(100) { 2 }) }
        val alice = phone("alice", "Alice", aliceDevice)
        val bob = phone("bob", "Bob", bobDevice)

        alice.hostGame()
        bob.findGames()
        settle()
        val found = bob.uiState.value.discoveredEndpoints.single()
        assertEquals("Alice", found.endpointName)

        bob.joinGame(found.endpointId)
        settle()
        assertTrue(bob.uiState.value.connecting)
        val code = assertNotNull(bob.uiState.value.pendingConnection).authenticationDigits
        assertEquals(code, alice.uiState.value.pendingConnection?.authenticationDigits)
        alice.acceptConnection()
        bob.acceptConnection()
        settle()
        assertNull(alice.uiState.value.pendingConnection)
        assertEquals(listOf("Alice", "Bob"), bob.uiState.value.session?.players?.map { it.displayName })

        assertEquals(false, alice.uiState.value.canStart)
        alice.bringPicked(listOf("content://alice/1"))
        bob.bringPicked(listOf("content://bob/1"))
        settle()
        assertTrue(alice.uiState.value.canStart)

        alice.startGame()
        settle()
        repeat(2) {
            val aliceUi = alice.uiState.value
            val bobUi = bob.uiState.value
            assertEquals(SessionState.IN_ROUND, bobUi.session?.state)
            assertEquals(aliceUi.session?.currentRound?.mediaItemId, bobUi.session?.currentRound?.mediaItemId)
            assertNotNull(aliceUi.currentRoundUri)
            assertNotNull(bobUi.currentRoundUri)
            val mediaId = assertNotNull(aliceUi.session?.currentRound?.mediaItemId)
            val owner = assertNotNull(aliceUi.session?.mediaOwners?.get(mediaId))

            // Both vote, the photo's owner included (spec §1).
            alice.submitVote(owner)
            bob.submitVote(owner)
            settle()
            assertEquals(SessionState.REVEAL, bob.uiState.value.session?.state)
            alice.nextRound()
            settle()
        }

        assertEquals(SessionState.ENDED, bob.uiState.value.session?.state)
        assertEquals(mapOf("alice" to 2, "bob" to 2), alice.uiState.value.session?.scores)

        // Bob turns down the renewal his own photos bring up, then the host offers it to everyone.
        alice.returnToLobby()
        settle()
        bob.declineRenewal()
        assertNull(bob.uiState.value.renewalOffer)
        assertTrue(alice.uiState.value.canOfferRenewal)
        assertEquals(false, bob.uiState.value.canOfferRenewal, "only the host can")
        alice.offerRenewalToEveryone()
        settle()
        assertEquals(RenewalOffer(shownPhotos = 1, newPhotos = 1), bob.uiState.value.renewalOffer)
        assertTrue(alice.uiState.value.renewalOfferedToEveryone)
        assertEquals(false, bob.uiState.value.renewalOfferedToEveryone, "the host's button is not Bob's")

        alice.leaveSession()
        settle()
        assertEquals(Role.NONE, bob.uiState.value.role)
        assertNull(bob.uiState.value.session)
        assertNotNull(bob.uiState.value.error)
    }
}
