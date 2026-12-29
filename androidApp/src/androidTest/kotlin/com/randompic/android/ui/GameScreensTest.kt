package com.randompic.android.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.Player
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals

/** Each game screen, rendered on the CI emulators: what it shows and what each tap reports. */
@RunWith(AndroidJUnit4::class)
class GameScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val alice = Player("alice", "Alice", "local", isHost = true)
    private val bob = Player("bob", "Bob", "e1", isHost = false)
    private val taps = mutableListOf<String>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { RandomPicTheme(content) }

    private fun start(
        discovering: Boolean = false,
        connecting: Boolean = false,
        endpoints: List<DiscoveredEndpoint> = emptyList(),
        displayName: String = "Alice"
    ) =
        show {
            StartScreen(
                displayName = displayName,
                discovering = discovering,
                connecting = connecting,
                endpoints = endpoints,
                onNameChanged = { taps += "name $it" },
                onHostClicked = { taps += "host" },
                onJoinClicked = { taps += "join" },
                onCancelJoinClicked = { taps += "cancel" },
                onEndpointSelected = { taps += "endpoint $it" }
            )
        }

    @Test
    fun theStartScreenTakesTheNameAndHostsOrJoins() {
        start()
        compose.onNodeWithTag(TestTags.NAME_FIELD).performTextReplacement("Bob")
        compose.onNodeWithText("HOST GAME").performClick()
        compose.onNodeWithText("JOIN GAME").performClick()
        assertEquals(listOf("name Bob", "host", "join"), taps)
    }

    @Test
    fun withoutANameTheStartScreenAsksForOneBeforeAnyGame() {
        start(displayName = "")
        compose.onNodeWithText("Choose the name the other players will see").assertIsDisplayed()
        compose.onNodeWithText("HOST GAME").assertIsNotEnabled()
        compose.onNodeWithText("JOIN GAME").assertIsNotEnabled()
        compose.onNodeWithText("HOST GAME").performClick()
        assertEquals(emptyList(), taps)
    }

    @Test
    fun whileJoiningTheStartScreenListsTheHostsFound() {
        start(discovering = true, endpoints = listOf(DiscoveredEndpoint("e1", "Alice's game")))
        compose.onNodeWithText("Looking for nearby games…").assertIsDisplayed()
        compose.onNodeWithText("Alice's game").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("endpoint e1", "cancel"), taps)
    }

    @Test
    fun onceAHostIsChosenTheStartScreenSaysItIsConnecting() {
        start(connecting = true)
        compose.onNodeWithText("Connecting to the host…").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("HOST GAME").fetchSemanticsNodes().size)
    }

    @Test
    fun theConnectionDialogShowsTheCodeToCompare() {
        show { ConnectionConfirmDialog(PendingConnection("e1", "Bob", "4821"), { taps += "accept" }, { taps += "decline" }) }
        compose.onNodeWithText("Connect to Bob?").assertIsDisplayed()
        compose.onNodeWithText("4821").assertIsDisplayed()
        compose.onNodeWithText("Accept").performClick()
        assertEquals(listOf("accept"), taps)
    }

    @Test
    fun theGalleryIsExplainedBeforeAnyRequestAndThePickerStaysAnOption() {
        show { GalleryExplanationDialog(onAllow = { taps += "allow" }, onPickInstead = { taps += "pick" }, onDismiss = {}) }
        compose.onNodeWithText("Bring your photos").assertIsDisplayed()
        compose.onNodeWithText("Pick photos myself").performClick()
        compose.onNodeWithText("Allow access").performClick()
        assertEquals(listOf("pick", "allow"), taps)
    }

    private fun lobby(isHost: Boolean, canStart: Boolean, mode: GameMode = GameModePresets.Competitive) = show {
        LobbyScreen(
            players = listOf(alice, bob),
            manifestSizes = mapOf("alice" to 3, "bob" to 1),
            isHost = isHost,
            currentMode = mode,
            modes = GameModePresets.beta,
            canStart = canStart,
            onChoosePhotosClicked = { taps += "import" },
            onStartGameClicked = { taps += "start" },
            onModeChanged = { taps += "mode ${it.name}" },
            onBackClicked = { taps += "leave" },
            onMinimumPhotosChanged = { taps += "minimum $it" },
            onRoundsChanged = { taps += "rounds $it" }
        )
    }

    private fun withMinimum(minCount: Int) =
        GameModePresets.Competitive.copy(importConstraint = MinimumPhotosConstraint(minCount))

    @Test
    fun theHostMovesTheMinimumByTensWithinTwentyAndAHundred() {
        lobby(isHost = true, canStart = false, mode = withMinimum(50))
        compose.onNodeWithText("At least 50 photos each").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MORE_PHOTOS).performClick()
        compose.onNodeWithTag(TestTags.FEWER_PHOTOS).performClick()
        assertEquals(listOf("minimum 60", "minimum 40"), taps)
    }

    @Test
    fun theMinimumStopsAtItsBounds() {
        lobby(isHost = true, canStart = false, mode = withMinimum(100))
        compose.onNodeWithTag(TestTags.MORE_PHOTOS).assertIsNotEnabled()
        compose.onNodeWithTag(TestTags.FEWER_PHOTOS).assertIsEnabled()
    }

    @Test
    fun aGuestSeesTheMinimumButCannotChangeIt() {
        lobby(isHost = false, canStart = false, mode = withMinimum(30))
        compose.onNodeWithText("At least 30 photos each").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag(TestTags.MORE_PHOTOS).fetchSemanticsNodes().size)
    }

    @Test
    fun theLobbyListsThePlayersAndTheirPhotos() {
        lobby(isHost = true, canStart = false)
        compose.onNodeWithText("Bob").assertIsDisplayed()
        compose.onNodeWithText("3 photos").assertIsDisplayed()
        compose.onNodeWithText("1 photo").assertIsDisplayed()
        compose.onNodeWithText("CHOOSE MY PHOTOS").performClick()
        compose.onNodeWithText("Leave").performClick()
        assertEquals(listOf("import", "leave"), taps)
    }

    @Test
    fun theHostStartsOnlyWhenTheGameCanStart() {
        lobby(isHost = true, canStart = false)
        compose.onNodeWithText("START GAME").assertIsNotEnabled()
    }

    @Test
    fun theHostStartsTheGame() {
        lobby(isHost = true, canStart = true)
        compose.onNodeWithText("START GAME").assertIsEnabled().performClick()
        assertEquals(listOf("start"), taps)
    }

    @Test
    fun theHostPicksABetaModeAndSpeedIsNotOffered() {
        lobby(isHost = true, canStart = false)
        compose.onNodeWithText("Mode: Competitive").performClick()
        compose.onNodeWithText("Casual").assertIsDisplayed()
        compose.onNodeWithText("Champion").performClick()
        assertEquals(0, compose.onAllNodesWithText("Speed").fetchSemanticsNodes().size)
        assertEquals(listOf("mode Champion"), taps)
    }

    @Test
    fun aGuestWaitsForTheHostInTheLobby() {
        lobby(isHost = false, canStart = true)
        compose.onNodeWithText("Host is configuring the game…").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("START GAME").fetchSemanticsNodes().size)
    }

    private fun round(uri: String? = null, hasVoted: Boolean = false) = show {
        RoundScreen(
            mediaUri = uri,
            mediaId = "m1",
            players = listOf(alice, bob),
            hasVoted = hasVoted,
            secondsRemaining = 12,
            onVoteSubmitted = { taps += "vote $it" }
        )
    }

    @Test
    fun aPlayerChoosesAnOwnerThenVotes() {
        round()
        compose.onNodeWithText("12s left").assertIsDisplayed()
        compose.onNodeWithText("SUBMIT VOTE").assertIsNotEnabled()
        compose.onNodeWithText("Bob").performClick()
        compose.onNodeWithText("SUBMIT VOTE").assertIsEnabled().performClick()
        assertEquals(listOf("vote bob"), taps)
    }

    @Test
    fun aPlayerCanNameThemselvesAsTheOwner() {
        // Everyone sees the same vote, the photo's owner included, and anyone can be named (spec §1).
        round()
        compose.onNodeWithText("Alice").performClick()
        compose.onNodeWithText("SUBMIT VOTE").assertIsEnabled().performClick()
        assertEquals(listOf("vote alice"), taps)
    }

    @Test
    fun aPlayerWhoVotedWaits() {
        round(hasVoted = true)
        compose.onNodeWithText("Vote submitted. Waiting for the others…").assertIsDisplayed()
    }

    @Test
    fun thePhotoShowsOnceItIsReadable() {
        round(uri = null)
        compose.onNodeWithTag(TestTags.PHOTO_LOADING).assertIsDisplayed()
    }

    @Test
    fun aReceivedPhotoIsDecodedAndShown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "round-photo.png")
        file.outputStream().use { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }

        round(uri = file.toURI().toString())
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(TestTags.ROUND_PHOTO) == 1 }
        compose.onNodeWithTag(TestTags.ROUND_PHOTO).assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    @Test
    fun theRevealNamesTheOwnerAndOnlyTheHostMovesOn() {
        show { RevealScreen(null, "Bob", isHost = true, onNextRoundClicked = { taps += "next" }) }
        compose.onNodeWithText("Bob’s photo!").assertIsDisplayed()
        compose.onNodeWithText("NEXT ROUND").performClick()
        assertEquals(listOf("next"), taps)
    }

    @Test
    fun aGuestWaitsForTheHostAfterTheReveal() {
        show { RevealScreen(null, "Bob", isHost = false, onNextRoundClicked = {}) }
        compose.onNodeWithText("Waiting for host…").assertIsDisplayed()
    }

    @Test
    fun theScoresRankThePlayers() {
        show { ScoreScreen(mapOf("alice" to 1, "bob" to 3), listOf(alice, bob), isHost = true, showScores = true, onReturnToLobbyClicked = { taps += "lobby" }) }
        compose.waitForIdle()
        compose.onNodeWithText("1. Bob").assertIsDisplayed()
        compose.onNodeWithText("2. Alice").assertIsDisplayed()
        compose.onNodeWithText("3 pts").assertIsDisplayed()
        compose.onNodeWithText("RETURN TO LOBBY").performClick()
        assertEquals(listOf("lobby"), taps)
    }

    @Test
    fun aModeWithoutScoreShowsNoPoints() {
        show { ScoreScreen(emptyMap(), listOf(alice, bob), isHost = false, showScores = false, onReturnToLobbyClicked = {}) }
        compose.waitForIdle()
        compose.onNodeWithText("1. Alice").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("0 pts").fetchSemanticsNodes().size)
    }
}
