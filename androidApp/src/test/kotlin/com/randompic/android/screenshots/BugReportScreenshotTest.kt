package com.randompic.android.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.report.testReports
import com.randompic.android.ui.BugReportScreen
import com.randompic.android.ui.StartScreen
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.BugReportController
import com.randompic.diagnostics.ReportCategory
import com.randompic.diagnostics.SendResult
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bug report (issue #53), drawn like the other screens: see [GameScreensScreenshotTest]. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class BugReportScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, content: @Composable () -> Unit) {
        compose.setContent { RandomPicTheme(content) }
        compose.waitForIdle()
        reportingScreenshotFailure(name) { compose.onRoot().captureRoboImage(referencePath(name)) }
    }

    private fun captureReport(name: String, steps: BugReportController.() -> Unit) {
        val reports = testReports { SendResult.Retryable }.apply {
            chooseCategory(ReportCategory.VOTING)
            describe("La photo de la manche 3 n’est jamais arrivée sur mon téléphone.")
            steps()
        }
        capture(name) {
            val state by reports.uiState.collectAsState()
            BugReportScreen(state, reports, onBack = {})
        }
    }

    @Test
    fun writing() = captureReport("report_writing") {}

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun writingInFrench() = captureReport("report_writing_fr") {}

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun writingWithLargeText() = captureReport("report_writing_large_text_fr") {}

    @Test
    fun checking() = captureReport("report_checking") { check() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun checkingInFrench() = captureReport("report_checking_fr") { check() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun checkingWithLargeText() = captureReport("report_checking_large_text_fr") { check() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun keptInFrench() = captureReport("report_kept_fr") {
        check()
        send()
    }

    @Composable
    private fun StartWithTheLink() = StartScreen(
        "Alice", discovering = false, connecting = false, endpoints = emptyList(), {}, {}, {}, {}, {}, onReportClicked = {}
    )

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun startWithTheLinkInFrench() = capture("start_report_fr") { StartWithTheLink() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun startWithTheLinkAndLargeText() = capture("start_report_large_text_fr") { StartWithTheLink() }
}
