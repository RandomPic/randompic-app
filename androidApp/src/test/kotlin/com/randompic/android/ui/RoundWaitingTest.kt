package com.randompic.android.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.FakeMediaPreparer
import com.randompic.android.game.FakeSessionFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.InMemoryPlayerStore
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.model.Player
import com.randompic.model.Round
import com.randompic.model.SessionState
import kotlinx.coroutines.flow.update
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals

/** Until a round opens, a phone that has its photo looks like one that waits for it (decision D9, issue #241). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RoundWaitingTest {

    @get:Rule
    val compose = createComposeRule()

    private val alice = Player("alice", "Alice", "local", isHost = true)
    private val bob = Player("bob", "Bob", "e1", isHost = false)

    private val photo: String by lazy {
        val file = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "round.png")
        file.outputStream().use {
            Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        file.toURI().toString()
    }

    @Test
    fun aPhoneThatHasThePhotoWaitsLikeTheOthers() {
        var open by mutableStateOf(false)
        val votes = mutableListOf<String>()
        compose.setContent {
            RandomPicTheme {
                RoundScreen(
                    photo, "m1", listOf(alice, bob), hasVoted = false, secondsRemaining = if (open) 20 else null,
                    onVoteSubmitted = { votes += it }, isOpen = open
                )
            }
        }
        compose.onNodeWithTag(TestTags.PHOTO_LOADING).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ROUND_PHOTO).assertDoesNotExist()
        compose.onNodeWithText("Sending the photo to every phone…").assertIsDisplayed()
        compose.onNodeWithText("Bob").assertIsNotEnabled()

        open = true
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(TestTags.ROUND_PHOTO).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sending the photo to every phone…").assertDoesNotExist()
        compose.onNodeWithText("20 seconds left").assertIsDisplayed()
        compose.onNodeWithText("Bob").assertIsEnabled().performClick()
        compose.onNodeWithText("Submit vote", ignoreCase = true).performClick()
        assertEquals(listOf("bob"), votes)
    }

    @Test
    fun theGameShowsTheWaitUntilTheHostOpensTheRound() {
        val sessions = FakeSessionFactory()
        val game = GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer())
        game.hostGame()
        val host = sessions.hosts.single()
        fun show(isOpen: Boolean) = host.state.update {
            val round = Round("m1", startedAt = 0, isOpen = isOpen)
            it.copy(session = it.session.copy(state = SessionState.IN_ROUND, roundNumber = 1, currentRound = round), currentRoundUri = photo)
        }
        show(isOpen = false)
        compose.setContent { RandomPicTheme { GameApp(game) } }
        compose.onNodeWithTag(TestTags.PHOTO_LOADING).assertIsDisplayed()

        show(isOpen = true)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(TestTags.ROUND_PHOTO).fetchSemanticsNodes().isNotEmpty() }
    }
}
