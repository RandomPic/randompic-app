package com.randompic.android.simulation

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.MainActivity
import com.randompic.android.ui.TestTags
import com.randompic.android.ui.simulatedGameTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertTrue

/**
 * A whole game on one emulator against two simulated players (issue #19): the real app, its view
 * model and controllers, the fake network instead of the radio. They join the lobby, offer sample
 * photos and vote; this phone votes too, sees each reveal, and ends on the scores.
 */
@RunWith(AndroidJUnit4::class)
class SimulatedGameTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun simulatedPlayersJoinVoteAndTheGameEndsOnTheScores() {
        // A fresh install has no name yet, and no game starts without one.
        compose.onNodeWithTag(TestTags.NAME_FIELD).performTextReplacement("Alice")
        compose.onNodeWithTag(simulatedGameTag(2)).performClick()

        // Each simulated player asks to join; this phone checks the code and accepts, as with a person.
        repeat(2) {
            compose.waitFor(hasText("Accept"))
            compose.onNodeWithText("Accept").performClick()
        }
        compose.waitFor(hasText("Ana (sim)"))
        compose.onNodeWithText("Ben (sim)").assertIsDisplayed()
        // Three sample photos each, offered once joined.
        compose.waitFor(hasText("3 photos"), count = 2)

        compose.onNodeWithText("START GAME").performClick()

        var rounds = 0
        while (!compose.has(hasText("Final Scores"))) {
            // The owner's photo, received through the fake network and decoded from its file.
            compose.waitFor(hasTestTag(TestTags.ROUND_PHOTO))
            compose.onNodeWithText("Whose photo is this?").assertIsDisplayed()
            compose.onNodeWithText("Ana (sim)").performClick()
            compose.onNodeWithText("SUBMIT VOTE").performClick()

            // The simulated players vote within seconds, well before the 30-second timer.
            compose.waitFor(hasText("NEXT ROUND"), timeoutMs = 20_000)
            compose.onNodeWithText("It was…").assertIsDisplayed()
            compose.onNodeWithText("NEXT ROUND").performClick()
            rounds++
            compose.waitUntil(10_000) { compose.has(hasTestTag(TestTags.PHOTO_LOADING)) || compose.has(hasTestTag(TestTags.ROUND_PHOTO)) || compose.has(hasText("Final Scores")) }
        }

        assertTrue(rounds == 6, "one round per photo, got $rounds")
        compose.onNodeWithText("RETURN TO LOBBY").assertIsDisplayed()
        compose.onNodeWithText("Ana (sim)", substring = true).assertExists()
    }

    private fun AndroidComposeTestRule<*, *>.has(matcher: SemanticsMatcher, count: Int = 1): Boolean =
        onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size >= count

    private fun AndroidComposeTestRule<*, *>.waitFor(matcher: SemanticsMatcher, count: Int = 1, timeoutMs: Long = 15_000) =
        waitUntil(timeoutMs) { has(matcher, count) }
}
