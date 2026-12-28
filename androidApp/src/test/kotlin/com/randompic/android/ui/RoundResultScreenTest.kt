package com.randompic.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.FakeHostSession
import com.randompic.android.game.FakeMediaPreparer
import com.randompic.android.game.FakeSessionFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.InMemoryPlayerStore
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.SessionState
import com.randompic.model.Vote
import com.randompic.session.ClientPhase
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.flow.update
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The result of a round tells this player how they did (issue #238), from the host's state. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RoundResultScreenTest {

    @get:Rule
    val compose = createComposeRule()

    /** Shows the result of a photo of Alice's to a guest, Bob, who [guessed] someone or did not vote. */
    private fun show(mode: GameMode, guessed: String?) {
        val sessions = FakeSessionFactory()
        val game = GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer())
        game.findGames()
        val me = game.uiState.value.localPlayerId
        val session = FakeHostSession(LocalPlayer("host", "Alice")).state.value.session
        sessions.guests.single().state.update {
            it.copy(
                phase = ClientPhase.JOINED,
                session = session.copy(
                    mode = mode, state = SessionState.REVEAL, roundNumber = 1,
                    players = listOf(Player("host", "Alice", "local", isHost = true), Player(me, "Bob", "e1", isHost = false)),
                    scores = if (mode == GameModePresets.Casual) emptyMap() else mapOf("host" to 2, me to 5),
                    currentRound = Round(
                        "m1", startedAt = 0, revealedOwnerId = "host",
                        votes = guessed?.let { name -> mapOf(me to Vote(name, elapsedMs = 900)) }.orEmpty()
                    )
                )
            )
        }
        compose.setContent { RandomPicTheme { GameApp(game) } }
    }

    @Test
    fun aRightGuessShowsItsPointsAndTheRanking() {
        show(GameModePresets.Competitive, guessed = "host")
        compose.onNodeWithText("You got it!").assertIsDisplayed().assertTextContains("+1 pt")
        compose.onNodeWithText("1. Bob").performScrollTo().assertTextContains("+1").assertTextContains("5 pts")
        compose.onNodeWithText("2. Alice").performScrollTo().assertTextContains("2 pts")
    }

    @Test
    fun aWrongGuessIsSaid() {
        show(GameModePresets.Competitive, guessed = "someone")
        compose.onNodeWithText("Wrong guess").assertIsDisplayed().assertTextContains("+0 pts")
    }

    @Test
    fun aMissingVoteIsSaid() {
        show(GameModePresets.Competitive, guessed = null)
        compose.onNodeWithText("No vote").assertIsDisplayed()
    }

    @Test
    fun casualShowsNeitherPointsNorRanking() {
        show(GameModePresets.Casual, guessed = "host")
        compose.onNodeWithText("You got it!").assertIsDisplayed()
        compose.onNode(hasText("pt", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("1. ", substring = true)).assertDoesNotExist()
    }
}
