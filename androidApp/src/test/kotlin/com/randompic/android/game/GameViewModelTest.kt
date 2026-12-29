package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.app.GameError
import com.randompic.app.Role
import com.randompic.game.GameModePresets
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.Vote
import com.randompic.session.ClientError
import com.randompic.session.ClientPhase
import com.randompic.session.HostError
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The view model only forwards taps to the session and renders its state (issue #18). */
@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelTest {

    private val sessions = FakeSessionFactory()
    private val preparer = FakeMediaPreparer()
    private val store = ViewModelStore()
    private lateinit var viewModel: GameViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(), sessions, preparer) } }
        viewModel = ViewModelProvider.create(store, factory)[GameViewModel::class]
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private val ui get() = viewModel.uiState.value
    private fun host() = sessions.hosts.single()
    private fun guest() = sessions.guests.last()

    @Test
    fun startsOnTheStartScreen() {
        assertEquals(Role.NONE, ui.role)
        assertNull(ui.session)
        assertEquals("Me", ui.displayName)
        assertTrue(sessions.hosts.isEmpty() && sessions.guests.isEmpty())
    }

    @Test
    fun theNameIsStoredTrimmedAndABlankOneIsIgnored() {
        viewModel.setDisplayName("  Alice  ")
        assertEquals("Alice", ui.displayName)
        viewModel.setDisplayName("   ")
        assertEquals("Alice", ui.displayName)
    }

    @Test
    fun noGameIsHostedOrSearchedBeforeThePlayerHasAName() {
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(name = ""), sessions, preparer) } }
        val firstLaunch = ViewModelProvider.create(ViewModelStore(), factory)[GameViewModel::class]

        firstLaunch.hostGame()
        firstLaunch.findGames()

        assertEquals("", firstLaunch.uiState.value.displayName)
        assertTrue(sessions.hosts.isEmpty() && sessions.guests.isEmpty())
        assertEquals(Role.NONE, firstLaunch.uiState.value.role)
    }

    @Test
    fun aTypedNameIsCleanedBeforeItIsStored() {
        viewModel.setDisplayName("\u202EAl\u0000ice" + "e".repeat(100))

        assertEquals("Alice" + "e".repeat(19), ui.displayName)
    }

    @Test
    fun hostingStartsAHostSessionUnderThePlayersName() {
        viewModel.setDisplayName("Alice")
        viewModel.hostGame()

        assertEquals("Alice", host().player.displayName)
        assertEquals("me", host().player.id)
        assertEquals(listOf("start"), host().calls)
        assertEquals(Role.HOST, ui.role)
        assertTrue(ui.isHost)
        assertEquals(SessionState.LOBBY, ui.session?.state)
    }

    @Test
    fun theHostSeesOneWaitingGuestAtATimeAndAnswersThatOne() {
        viewModel.hostGame()
        val first = PendingConnection("e1", "Bob", "1234")
        host().state.update { it.copy(pendingConnections = listOf(first, PendingConnection("e2", "Carol", "5678"))) }

        assertEquals(first, ui.pendingConnection)
        viewModel.acceptConnection()
        viewModel.rejectConnection()
        assertEquals(listOf("start", "accept e1", "reject e1"), host().calls)
    }

    @Test
    fun theHostsActionsGoToTheHostSession() {
        viewModel.hostGame()
        viewModel.changeMode(GameModePresets.Champion)
        viewModel.changeMinimumPhotos(30)
        viewModel.changeRounds(15)
        viewModel.startGame()
        viewModel.submitVote("bob")
        viewModel.nextRound()
        viewModel.endGame()
        viewModel.returnToLobby()
        viewModel.offerRenewalToEveryone()

        assertEquals(
            listOf(
                "start", "mode Champion", "minimum 30", "rounds 15", "startGame", "vote bob", "nextRound", "endGame",
                "returnToLobby", "offerRenewal"
            ),
            host().calls
        )
    }

    @Test
    fun theStartButtonFollowsTheSession() {
        viewModel.hostGame()
        assertFalse(ui.canStart)
        host().startable = true
        host().state.update { it.copy(session = it.session.copy(manifestSizes = mapOf("me" to 1))) }
        assertTrue(ui.canStart)
    }

    @Test
    fun hostErrorsAreShownAndDismissedThroughTheSession() {
        viewModel.hostGame()
        host().state.update { it.copy(error = HostError.NotEnoughPlayers) }

        assertEquals(GameError.Host(HostError.NotEnoughPlayers), ui.error)
        viewModel.dismissError()
        assertEquals("dismissError", host().calls.last())
    }

    @Test
    fun theMenuOffersTheBetaModesWithoutSpeed() {
        assertEquals(listOf("Casual", "Competitive", "Champion"), viewModel.availableModes.map { it.name })
        assertFalse(GameModePresets.Speed in viewModel.availableModes)
    }

    @Test
    fun pickedPhotosAreOfferedOnceEach() {
        viewModel.hostGame()
        viewModel.bringPicked(listOf("content://a", "content://b", "content://a"))
        viewModel.bringPicked(listOf("content://a"))

        val offered = host().calls.filter { it.startsWith("media") }
        assertEquals(1, offered.size)
        assertTrue("prepared://a" in offered.single() && "prepared://b" in offered.single())
    }

    @Test
    fun onlyThePreparedCopiesAreOffered() {
        viewModel.hostGame()
        viewModel.bringPicked(listOf("content://a", "content://broken", "content://c"))

        assertEquals(listOf("content://a", "content://c"), preparer.prepared)
        val offered = host().calls.single { it.startsWith("media") }
        assertFalse("content://" in offered, "no picked original is offered: $offered")
        assertTrue("prepared://a" in offered && "prepared://c" in offered)
    }

    @Test
    fun photosThatCannotBePreparedAreNotOffered() {
        viewModel.hostGame()
        viewModel.bringPicked(listOf("content://broken"))

        assertTrue(host().calls.none { it.startsWith("media") })
        assertEquals(GameError.PhotosUnreadable(1), ui.error, "and the player is told")
    }

    @Test
    fun preparedCopiesAreDeletedWhenTheSessionEnds() {
        viewModel.hostGame()
        val before = preparer.clears

        viewModel.leaveSession()

        assertEquals(before + 1, preparer.clears)
    }

    @Test
    fun theVoteComesFromTheSession() {
        viewModel.hostGame()
        host().state.update {
            it.copy(
                session = it.session.copy(
                    state = SessionState.IN_ROUND,
                    mediaOwners = mapOf("m1" to "me"),
                    currentRound = Round(mediaItemId = "m1", startedAt = 0, votes = mapOf("me" to Vote("bob", 10)))
                ),
                currentRoundUri = "content://a"
            )
        }
        assertTrue(ui.hasVoted, "the owner of the photo votes like everyone")
        assertEquals("content://a", ui.currentRoundUri)
    }

    @Test
    fun findingGamesStartsAGuestThatLooksForHosts() {
        viewModel.findGames()
        guest().state.update {
            it.copy(phase = ClientPhase.DISCOVERING, discoveredEndpoints = listOf(DiscoveredEndpoint("e1", "Alice")))
        }

        assertEquals(listOf("start", "startDiscovery"), guest().calls)
        assertEquals(Role.GUEST, ui.role)
        assertTrue(ui.discovering)
        assertEquals(listOf("Alice"), ui.discoveredEndpoints.map { it.endpointName })
    }

    @Test
    fun theGuestsActionsGoToTheGuestSession() {
        viewModel.findGames()
        viewModel.joinGame("e1")
        guest().state.update {
            it.copy(phase = ClientPhase.CONNECTING, pendingConnection = PendingConnection("e1", "Alice", "1234"))
        }
        assertTrue(ui.connecting)
        viewModel.acceptConnection()
        val lobby = Session("s", "alice", GameModePresets.Competitive, emptyList(), state = SessionState.LOBBY)
        guest().state.update { it.copy(phase = ClientPhase.JOINED, pendingConnection = null, session = lobby) }
        viewModel.bringPicked(listOf("content://a"))
        viewModel.submitVote("alice")
        viewModel.cancelDiscovery()

        assertEquals("join e1", guest().calls[2])
        assertEquals("accept", guest().calls[3])
        assertTrue(guest().calls[4].startsWith("media"))
        assertEquals(listOf("vote alice", "cancelDiscovery"), guest().calls.drop(5))
    }

    @Test
    fun aJoinedGuestIsStillConnectingUntilTheHostsFirstState() {
        viewModel.findGames()
        guest().state.update { it.copy(phase = ClientPhase.JOINED) }
        assertTrue(ui.connecting)

        guest().state.update { it.copy(session = Session("s", "alice", GameModePresets.Competitive, emptyList(), state = SessionState.LOBBY)) }
        assertFalse(ui.connecting)
        assertEquals(SessionState.LOBBY, ui.session?.state)
    }

    @Test
    fun aDeclinedGuestLooksAgainWithTheSameSession() {
        viewModel.findGames()
        guest().state.update { it.copy(phase = ClientPhase.IDLE, error = ClientError.ConnectionDeclined) }
        assertEquals(GameError.Guest(ClientError.ConnectionDeclined), ui.error)

        viewModel.findGames()
        assertEquals(1, sessions.guests.size)
        assertEquals("startDiscovery", guest().calls.last())
    }

    @Test
    fun aGuestWhoLostTheHostIsBackOnTheStartScreenWithTheReason() {
        viewModel.findGames()
        val lost = guest()
        lost.state.update { it.copy(phase = ClientPhase.ENDED, error = ClientError.HostLost) }

        assertEquals(Role.NONE, ui.role)
        assertNull(ui.session)
        assertEquals(GameError.Guest(ClientError.HostLost), ui.error)

        viewModel.dismissError()
        assertNull(ui.error)
        viewModel.findGames()
        assertEquals(2, sessions.guests.size)
        // The ended session no longer drives the screens.
        lost.state.update { it.copy(error = ClientError.HostEndedSession) }
        assertNull(ui.error)
    }

    @Test
    fun hostingAfterLookingForGamesLeavesTheGuestSession() {
        viewModel.findGames()
        viewModel.hostGame()

        assertEquals("leave", guest().calls.last())
        assertEquals(Role.HOST, ui.role)
    }

    @Test
    fun leavingClosesTheSessionAndReturnsToTheStartScreen() {
        viewModel.hostGame()
        viewModel.leaveSession()

        assertEquals("close", host().calls.last())
        assertEquals(Role.NONE, ui.role)
        assertNull(ui.session)
        // The closed session no longer drives the screens.
        host().state.update { it.copy(error = HostError.NotEnoughPhotos(listOf("Bob"))) }
        assertNull(ui.error)
    }

    @Test
    fun clearingTheViewModelEndsTheSessionAndReleasesTheTransport() {
        viewModel.hostGame()
        store.clear()

        assertEquals("close", host().calls.last())
        assertTrue(sessions.released)
    }
}
