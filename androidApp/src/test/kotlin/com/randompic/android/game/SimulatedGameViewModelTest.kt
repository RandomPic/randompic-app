package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.app.Role
import com.randompic.app.SimulatedGames
import com.randompic.model.SessionState
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The view model's way into a simulated game (issue #19), with and without the debug feature. */
@OptIn(ExperimentalCoroutinesApi::class)
class SimulatedGameViewModelTest {

    private class RecordingGames : SimulatedGames {
        val counts = mutableListOf<Int>()
        val hosts = mutableListOf<FakeHostSession>()
        override fun host(player: LocalPlayer, scope: CoroutineScope, simulatedPlayers: Int): HostSession {
            counts += simulatedPlayers
            return FakeHostSession(player).also { hosts += it }
        }
    }

    private val sessions = FakeSessionFactory()
    private val stores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        Dispatchers.resetMain()
    }

    private fun viewModel(games: SimulatedGames?): GameViewModel {
        val store = ViewModelStore().also { stores += it }
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer(), games) } }
        return ViewModelProvider.create(store, factory)[GameViewModel::class]
    }

    @Test
    fun aDebugBuildHostsTheSimulatedGameWithoutTheRadio() {
        val games = RecordingGames()
        val viewModel = viewModel(games)

        viewModel.hostSimulatedGame(3)

        assertEquals(listOf(3), games.counts)
        assertEquals(listOf("start"), games.hosts.single().calls)
        assertTrue(sessions.hosts.isEmpty(), "no Nearby session")
        assertEquals(Role.HOST, viewModel.uiState.value.role)
        assertEquals(SessionState.LOBBY, viewModel.uiState.value.session?.state)

        viewModel.leaveSession()
        assertEquals(listOf("start", "close"), games.hosts.single().calls)
    }

    @Test
    fun aReleaseBuildHasNoSimulatedGame() {
        val viewModel = viewModel(games = null)

        viewModel.hostSimulatedGame(3)

        assertEquals(Role.NONE, viewModel.uiState.value.role)
        assertNull(viewModel.uiState.value.session)
        assertTrue(sessions.hosts.isEmpty())
    }
}
