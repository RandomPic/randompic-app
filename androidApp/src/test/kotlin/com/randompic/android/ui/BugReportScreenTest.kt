package com.randompic.android.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.report.testReports
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.BugReportController
import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.RingBufferDiagnosticLog
import com.randompic.diagnostics.SendResult
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reporting a bug, tap by tap, with the real controller and a fake relay (issue #53). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h914dp")
class BugReportScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<String>()
    private var answer: SendResult = SendResult.Sent
    private var network = CompletableDeferred(Unit)
    private var closed = false
    private val log = RingBufferDiagnosticLog { 1_000 }

    private val controller = testReports(log) { payload ->
        sent += payload
        network.await()
        answer
    }

    private fun show() {
        controller.open()
        compose.setContent {
            val state by controller.uiState.collectAsState()
            RandomPicTheme { BugReportScreen(state, controller, onBack = { closed = true }) }
        }
    }

    private fun writeAndCheck(description: String = "The photo never came") {
        compose.onNodeWithTag(TestTags.REPORT_DESCRIPTION).performScrollTo().performTextInput(description)
        compose.onNodeWithText("SEE WHAT WILL BE SENT").performScrollTo().performClick()
    }

    @Test
    fun thePlayerReadsTheWholeReportThenSendsIt() {
        repeat(60) { log.record { at -> DiagnosticEvent.RoundAdvanced(at, it) } }
        show()
        compose.onNodeWithText("SEE WHAT WILL BE SENT").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Voting").performScrollTo().performClick()
        compose.onNodeWithText("Voting").assertIsSelected()

        writeAndCheck()

        compose.onNodeWithTag(TestTags.REPORT_PAYLOAD).performScrollToNode(hasText("\"VOTING\"", substring = true))
        compose.onNodeWithTag(TestTags.REPORT_PAYLOAD).performScrollToNode(hasText("The photo never came", substring = true))
        compose.onNodeWithTag(TestTags.REPORT_PAYLOAD).performScrollToNode(hasText("\"roundNumber\": 59", substring = true))
        assertTrue(sent.isEmpty(), "nothing leaves before the tap on SEND")

        // Always in reach, however long the report is.
        compose.onNodeWithText("SEND").assertIsDisplayed().assertIsEnabled().performClick()

        assertEquals(1, sent.size)
        assertTrue("The photo never came" in sent.single())
        compose.onNodeWithText("Thank you! Your report was sent.").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        assertTrue(closed)
    }

    @Test
    fun theFieldShowsOnlyTheTextThatIsKept() {
        show()
        compose.onNodeWithTag(TestTags.REPORT_DESCRIPTION).performScrollTo().performTextInput("a".repeat(BugReportController.MAX_DESCRIPTION_LENGTH + 5))

        compose.onNodeWithTag(TestTags.REPORT_DESCRIPTION)
            .assert(hasText("a".repeat(BugReportController.MAX_DESCRIPTION_LENGTH)))
    }

    @Test
    fun backFromTheReportReturnsToTheTextThenLeaves() {
        show()
        writeAndCheck()

        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("The photo never came").assertIsDisplayed()
        assertTrue(!closed)

        compose.onNodeWithText("Back").performClick()
        assertTrue(closed)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun whileSendingThereIsNothingToTapTwice() {
        network = CompletableDeferred()
        show()
        writeAndCheck()
        compose.onNodeWithText("SEND").performClick()

        compose.onNodeWithText("Sending your report…").assertIsDisplayed()
        compose.onNodeWithText("SEND").assertDoesNotExist()
    }

    @Test
    fun offlineThePlayerKnowsTheReportWillLeaveLater() {
        answer = SendResult.Retryable
        show()
        writeAndCheck()
        compose.onNodeWithText("SEND").performClick()

        compose.onNodeWithText(
            "Your report could not be sent for now. RandomPic will send it the next time you open the app with internet."
        ).assertIsDisplayed()
    }

    @Test
    fun aRefusalIsSaid() {
        answer = SendResult.Rejected(400)
        show()
        writeAndCheck()
        compose.onNodeWithText("SEND").performClick()

        compose.onNodeWithText("Your report could not be sent.").assertIsDisplayed()
    }
}
