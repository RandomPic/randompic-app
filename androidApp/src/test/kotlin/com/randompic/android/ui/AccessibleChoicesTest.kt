package com.randompic.android.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
import com.randompic.media.AlbumChoice
import com.randompic.media.AlbumSummary
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.model.GameMode
import com.randompic.model.MultiRoundTournament
import com.randompic.model.Player
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * What TalkBack hears of the choices of a game (issue #52): each one says what kind of control it
 * is and whether it is chosen, and the game modes go by their name in the phone's language.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AccessibleChoicesTest {

    @get:Rule
    val compose = createComposeRule()

    private val alice = Player("alice", "Alice", "local", isHost = true)
    private val bob = Player("bob", "Bob", "e1", isHost = false)
    private val isARadioButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun lobby(
        isHost: Boolean = true,
        mode: GameMode = GameModePresets.Competitive,
        onRoundsChanged: (Int) -> Unit = {},
        onModeChanged: (GameMode) -> Unit = {}
    ) = compose.setContent {
        RandomPicTheme {
            LobbyScreen(
                players = listOf(alice, bob),
                manifestSizes = mapOf("alice" to 3, "bob" to 2),
                isHost = isHost,
                currentMode = mode,
                modes = GameModePresets.beta,
                canStart = false,
                onChoosePhotosClicked = {},
                onStartGameClicked = {},
                onModeChanged = onModeChanged,
                onBackClicked = {},
                onRoundsChanged = onRoundsChanged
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

    private fun withRounds(rounds: Int) =
        GameModePresets.Competitive.copy(sessionStructure = MultiRoundTournament(rounds))

    @Test
    fun theHostMovesTheRoundsByFivesWithButtonsThatSayWhatTheyDo() {
        val chosen = mutableListOf<Int>()
        lobby(onRoundsChanged = { chosen += it })
        compose.onNodeWithText("10 rounds").assertIsDisplayed()

        compose.onNodeWithContentDescription("More rounds").performClick()
        compose.onNodeWithContentDescription("Fewer rounds").performClick()

        assertEquals(listOf(15, 5), chosen)
        compose.onNodeWithContentDescription("More photos").assertIsEnabled()
        compose.onNodeWithContentDescription("Fewer photos").assertIsEnabled()
    }

    @Test
    fun theRoundsStopAtTheirBounds() {
        lobby(mode = withRounds(20))
        compose.onNodeWithTag(TestTags.MORE_ROUNDS).assertIsNotEnabled()
        compose.onNodeWithTag(TestTags.FEWER_ROUNDS).assertIsEnabled()
    }

    @Test
    fun aGuestReadsTheRoundsButCannotChangeThem() {
        lobby(isHost = false, mode = withRounds(15))
        compose.onNodeWithText("15 rounds").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MORE_ROUNDS).assertDoesNotExist()
    }

    @Test
    fun eachFilterSaysItsStateWithItsLabel() {
        compose.setContent {
            RandomPicTheme {
                ImportFiltersDialog(
                    filters = ImportFilters(ImportPeriod.LAST_YEAR, AlbumChoice.EXCEPT, setOf("Moi")),
                    albums = listOf(AlbumSummary("Camera", 40), AlbumSummary("Moi", 12)),
                    onFiltersChanged = {},
                    onDismiss = {}
                )
            }
        }
        val isASwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val isACheckbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

        compose.onNodeWithTag(TestTags.SCREENSHOTS_SWITCH).assert(isASwitch).assertIsOn()
        compose.onNodeWithText("In the last year").performScrollTo().assert(isARadioButton).assertIsSelected()
        compose.onNodeWithText("At any time").assert(isARadioButton).assertIsNotSelected()
        compose.onNodeWithText("All folders but these").assert(isARadioButton).assertIsSelected()
        compose.onNodeWithText("Moi (12)").performScrollTo().assert(isACheckbox).assertIsOn()
        compose.onNodeWithText("Camera (40)").assert(isACheckbox).assertIsOff()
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
