package com.randompic.android.ui

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.FakeMediaPreparer
import com.randompic.android.game.FakeSessionFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.InMemoryPlayerStore
import com.randompic.android.report.testReports
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.BugReportController
import com.randompic.diagnostics.SendResult
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The way to the bug report: on the start screen, and only in an app that can send one (D4). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ReportEntryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun start(onReportClicked: (() -> Unit)?) = compose.setContent {
        RandomPicTheme {
            StartScreen("Alice", discovering = false, connecting = false, endpoints = emptyList(), {}, {}, {}, {}, {}, onReportClicked = onReportClicked)
        }
    }

    @Test
    fun anAppBuiltWithTheRelayOffersToReportABug() {
        var opened = false
        start { opened = true }

        compose.onNodeWithText("Report a bug").performScrollTo().assertHasClickAction().performClick()

        assertTrue(opened)
    }

    @Test
    fun anAppBuiltWithoutTheRelayDoesNot() {
        start(onReportClicked = null)

        compose.onNodeWithText("Open source licenses").assertExists()
        compose.onNodeWithText("Report a bug").assertDoesNotExist()
    }

    private fun app(reports: BugReportController?) {
        val game = GameViewModel(InMemoryPlayerStore(), FakeSessionFactory(), FakeMediaPreparer())
        compose.setContent { RandomPicTheme { GameApp(game, reports) } }
    }

    @Test
    fun theLinkOpensTheReportAndBackReturnsToTheStartScreen() {
        app(testReports())

        compose.onNodeWithText("Report a bug").performScrollTo().performClick()
        compose.onNodeWithText("What were you doing?").assertIsDisplayed()

        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("HOST GAME").assertIsDisplayed()
    }

    @Test
    fun aReportKeptEarlierAndRefusedIsSaidOnce() {
        var answer: SendResult = SendResult.Retryable
        val reports = testReports { answer }
        reports.describe("It froze")
        reports.check()
        reports.send()
        answer = SendResult.Rejected(400)
        reports.sendPending()

        app(reports)

        compose.onNodeWithText("The report you wrote earlier could not be sent.").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
        assertFalse(reports.uiState.value.keptReportRefused)
    }
}
