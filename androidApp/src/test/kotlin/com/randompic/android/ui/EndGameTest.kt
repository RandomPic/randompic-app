package com.randompic.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.FakeHostSession
import com.randompic.android.game.FakeMediaPreparer
import com.randompic.android.game.FakeSessionFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.InMemoryPlayerStore
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.model.Round
import com.randompic.model.SessionState
import kotlinx.coroutines.flow.update
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The host ends the game before its last round, and is asked to confirm (issue #234). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class EndGameTest {

    @get:Rule
    val compose = createComposeRule()

    private val sessions = FakeSessionFactory()

    private fun hostPlaying(): FakeHostSession {
        val game = GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer())
        game.hostGame()
        val host = sessions.hosts.single()
        host.goTo(SessionState.IN_ROUND, round = 3)
        compose.setContent { RandomPicTheme { GameApp(game) } }
        return host
    }

    private fun FakeHostSession.goTo(phase: SessionState, round: Int) = state.update {
        it.copy(
            session = it.session.copy(state = phase, roundNumber = round, currentRound = Round("m$round", startedAt = 0, deadlineAtMs = null))
        )
    }

    @Test
    fun theHostEndsTheGameOnceTheyConfirm() {
        val host = hostPlaying()
        compose.onNodeWithText("Round 3 of 10").assertIsDisplayed()

        compose.onNodeWithTag(TestTags.END_GAME).performClick()
        compose.onNodeWithText("End the game now?").assertIsDisplayed()
        assertFalse("endGame" in host.calls, "not before the host confirms")

        compose.onNodeWithText("Keep playing").performClick()
        compose.onNodeWithText("End the game now?").assertDoesNotExist()
        assertFalse("endGame" in host.calls)

        compose.onNodeWithTag(TestTags.END_GAME).performClick()
        compose.onNodeWithTag(TestTags.CONFIRM).performClick()
        assertTrue("endGame" in host.calls)
        compose.onNodeWithText("End the game now?").assertDoesNotExist()
    }

    @Test
    fun theQuestionStaysFromARoundToItsResultAndClosesWithTheGame() {
        val host = hostPlaying()
        compose.onNodeWithTag(TestTags.END_GAME).performClick()

        host.goTo(SessionState.REVEAL, round = 3)
        compose.onNodeWithText("End the game now?").assertIsDisplayed()

        host.goTo(SessionState.ENDED, round = 3)
        compose.onNodeWithText("End the game now?").assertDoesNotExist()

        // And does not come back with the next game.
        host.goTo(SessionState.IN_ROUND, round = 1)
        compose.onNodeWithText("Round 1 of 10").assertIsDisplayed()
        compose.onNodeWithText("End the game now?").assertDoesNotExist()
    }
}
