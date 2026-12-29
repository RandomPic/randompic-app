package com.randompic.android.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.FakeClientSession
import com.randompic.android.game.FakeHostSession
import com.randompic.android.game.FakeMediaPreparer
import com.randompic.android.game.FakeSessionFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.InMemoryPlayerStore
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.model.Round
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.flow.update
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Leaving a session, by its button or the system's back, asks first (issue #235). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LeavingTest {

    @get:Rule
    val compose = createComposeRule()

    private val sessions = FakeSessionFactory()
    private val game = GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer())
    private lateinit var back: OnBackPressedDispatcher

    private fun show() = compose.setContent {
        back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
        RandomPicTheme { GameApp(game) }
    }

    private fun pressBack() = compose.runOnIdle { back.onBackPressed() }

    private fun host(): FakeHostSession {
        game.hostGame()
        return sessions.hosts.single()
    }

    private fun Session.on(phase: SessionState) = copy(
        state = phase, roundNumber = 1,
        currentRound = if (phase == SessionState.ENDED) null else Round("m1", startedAt = 0, deadlineAtMs = null)
    )

    /** This phone as a guest of a host's session, on [phase]'s screen. */
    private fun guest(phase: SessionState): FakeClientSession {
        game.findGames()
        val guest = sessions.guests.single()
        val session = FakeHostSession(LocalPlayer("host", "Alice")).state.value.session
        guest.state.update { it.copy(phase = ClientPhase.JOINED, session = if (phase == SessionState.LOBBY) session else session.on(phase)) }
        return guest
    }

    private fun assertAskedThenLeaves(body: String, left: () -> Boolean) {
        compose.onNodeWithText("Leave the game?").assertIsDisplayed()
        compose.onNodeWithText(body).assertIsDisplayed()
        assertFalse(left(), "not before the player confirms")
        compose.onNodeWithText("Stay").performClick()
        compose.onNodeWithText("Leave the game?").assertDoesNotExist()
        assertFalse(left())

        pressBack()
        compose.onNodeWithTag(TestTags.CONFIRM).performClick()
        assertTrue(left())
        compose.onNodeWithText("JOIN GAME").assertIsDisplayed()
        compose.onNodeWithText("Leave the game?").assertDoesNotExist()
    }

    @Test
    fun aGuestLeavesARound() = guestLeavesFrom(SessionState.IN_ROUND)

    @Test
    fun aGuestLeavesAResult() = guestLeavesFrom(SessionState.REVEAL)

    @Test
    fun aGuestLeavesTheScores() = guestLeavesFrom(SessionState.ENDED)

    @Test
    fun aGuestLeavesTheLobby() = guestLeavesFrom(SessionState.LOBBY)

    private fun guestLeavesFrom(phase: SessionState) {
        val guest = guest(phase)
        show()
        compose.onNodeWithTag(TestTags.LEAVE).performClick()
        assertAskedThenLeaves("The others go on without you.") { "leave" in guest.calls }
    }

    @Test
    fun theHostIsToldThatLeavingClosesTheGame() {
        val host = host()
        show()
        pressBack()
        assertAskedThenLeaves("You are the host: it closes for everyone.") { "close" in host.calls }
    }

    @Test
    fun duringAGameTheHostChoosesBetweenTheScoresAndLeaving() {
        val host = host()
        host.state.update { it.copy(session = it.session.on(SessionState.IN_ROUND)) }
        show()
        pressBack()
        compose.onNodeWithText("End the game now?").assertIsDisplayed()
        compose.onNodeWithText("Leave and close it").performClick()
        assertTrue("close" in host.calls)
        assertFalse("endGame" in host.calls)
        compose.onNodeWithText("HOST GAME").assertIsDisplayed()
    }

    @Test
    fun aGuestGivesUpWhileConnecting() {
        game.findGames()
        val guest = sessions.guests.single()
        guest.state.update { it.copy(phase = ClientPhase.CONNECTING) }
        show()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue("leave" in guest.calls)
        assertNull(game.uiState.value.session)
        assertEquals(false, game.uiState.value.connecting)
        compose.onNodeWithText("JOIN GAME").assertIsDisplayed()
    }
}
