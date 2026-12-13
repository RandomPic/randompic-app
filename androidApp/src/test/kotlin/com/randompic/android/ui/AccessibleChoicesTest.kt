package com.randompic.android.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.Player
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * What TalkBack hears of the choices of a game (issue #52): each one is a radio button that says
 * whether it is chosen, and the game modes go by their name in the phone's language.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AccessibleChoicesTest {

    @get:Rule
    val compose = createComposeRule()

    private val alice = Player("alice", "Alice", "local", isHost = true)
    private val bob = Player("bob", "Bob", "e1", isHost = false)
    private val isARadioButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun lobby(onModeChanged: (GameMode) -> Unit = {}) = compose.setContent {
        RandomPicTheme {
            LobbyScreen(
                players = listOf(alice, bob),
                manifestSizes = mapOf("alice" to 3, "bob" to 2),
                isHost = true,
                currentMode = GameModePresets.Competitive,
                modes = GameModePresets.beta,
                canStart = false,
                onImportClicked = {},
                onStartGameClicked = {},
                onModeChanged = onModeChanged,
                onBackClicked = {}
            )
        }
    }

    @Test
    fun eachNameOfTheVoteIsARadioButtonThatSaysWhetherItIsChosen() {
        compose.setContent {
            RandomPicTheme { RoundScreen(null, "m1", listOf(alice, bob), hasVoted = false, secondsRemaining = 12, onVoteSubmitted = {}) }
        }
        compose.onNodeWithText("Bob").assert(isARadioButton).assertIsNotSelected()

        compose.onNodeWithText("Bob").performClick()

        compose.onNodeWithText("Bob").assertIsSelected()
        compose.onNodeWithText("Alice").assert(isARadioButton).assertIsNotSelected()
    }

    @Test
    fun eachModeIsARadioButtonThatSaysWhetherItIsChosen() {
        val chosen = mutableListOf<GameMode>()
        lobby(onModeChanged = { chosen += it })
        compose.onNodeWithText("Mode: Competitive").performClick()

        compose.onNodeWithText("Competitive").assert(isARadioButton).assertIsSelected()
        compose.onNodeWithText("Casual").assert(isARadioButton).assertIsNotSelected()
        compose.onNodeWithText("Casual").performClick()

        assertEquals(listOf(GameModePresets.Casual), chosen)
    }

    @Test
    @Config(qualifiers = "fr")
    fun theModesGoByTheirFrenchNameOnAPhoneInFrench() {
        lobby()

        compose.onNodeWithText("Mode\u00a0: Compétition").performClick()

        compose.onNodeWithText("Compétition").assertIsSelected()
        compose.onNodeWithText("Détente").assertIsNotSelected()
        compose.onNodeWithText("Championnat").assertIsNotSelected()
    }
}
