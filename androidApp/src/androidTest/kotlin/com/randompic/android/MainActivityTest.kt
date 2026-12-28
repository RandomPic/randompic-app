package com.randompic.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.randompic.android.transport.NearbyPermissions
import com.randompic.android.ui.TestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real app on the emulator, with its view model, controllers and Nearby: it opens on the start
 * screen, and hosting leads to the lobby, then back. No second phone, so no game is played here:
 * `GameViewModelPartyTest` plays one on the JVM.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @get:Rule(order = 0)
    val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(*NearbyPermissions.runtimePermissions().toTypedArray())

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun hostingOpensTheLobbyAndLeavingReturnsToTheStartScreen() {
        // A fresh install has no name yet, and no game starts without one.
        compose.onNodeWithTag(TestTags.NAME_FIELD).performTextReplacement("Alice")
        compose.onNodeWithText("HOST GAME").performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Session Lobby")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Mode: Competitive").assertIsDisplayed()
        // Alone in the lobby, without photos: the game cannot start.
        compose.onNodeWithText("START GAME").assertIsNotEnabled()

        compose.onNodeWithText("Leave").performClick()
        compose.onNodeWithTag(TestTags.CONFIRM).performClick()
        compose.onNodeWithText("JOIN GAME").assertIsDisplayed()
    }

    @Test
    fun theLobbySurvivesTheActivityBeingRecreated() {
        // Audit B3: rotating, or Android rebuilding the activity on the way back from the photo
        // picker, must not lose the session.
        compose.onNodeWithTag(TestTags.NAME_FIELD).performTextReplacement("Alice")
        compose.onNodeWithText("HOST GAME").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Session Lobby")).fetchSemanticsNodes().isNotEmpty() }

        compose.activityRule.scenario.recreate()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Session Lobby")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Mode: Competitive").assertIsDisplayed()
        compose.onNodeWithText("Leave").performClick()
        compose.onNodeWithTag(TestTags.CONFIRM).performClick()
        compose.onNodeWithText("JOIN GAME").assertIsDisplayed()
    }
}
