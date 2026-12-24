package com.randompic.android.ui

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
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
}
