package com.randompic.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.licenses.EmbeddedNotice
import com.randompic.licenses.License
import com.randompic.licenses.OpenSourceNotices
import com.randompic.licenses.ShippedLibrary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The open source licenses (issue #142): the list, a license's text, and the way back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LicensesScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val apache = License("Apache-2.0", "The Apache License, Version 2.0", "https://www.apache.org/licenses/LICENSE-2.0")
    private val notices = OpenSourceNotices(
        libraries = listOf(
            ShippedLibrary("androidx.activity:activity", "Activity", "1.13.0", null, null, listOf(apache)),
            ShippedLibrary(
                "com.google.android.gms:play-services-nearby", "play-services-nearby", "19.5.1", null, null,
                listOf(License("ASDKL", "Android Software Development Kit License", "https://developer.android.com/studio/terms.html")),
            ),
        ),
        embedded = listOf(
            EmbeddedNotice("Dagger", listOf("com.google.android.gms:play-services-nearby"), "Dagger notice.\n\nSecond paragraph."),
        ),
    )
    private var closed = false

    private fun show() = compose.setContent {
        RandomPicTheme {
            LicensesScreen(
                notices = notices,
                licenseText = { id -> if (id == "Apache-2.0") "Apache License\n\nTERMS AND CONDITIONS" else null },
                onBack = { closed = true },
            )
        }
    }

    @Test
    fun eachLibraryShowsItsVersionAndLicense() {
        show()

        compose.onNodeWithText("Activity").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("1.13.0 · The Apache License, Version 2.0").assertIsDisplayed()
        compose.onNodeWithText("19.5.1 · Android Software Development Kit License").assertIsDisplayed()
    }

    @Test
    fun aTapShowsTheLicenseTextAndBackReturnsToTheList() {
        show()

        compose.onNodeWithText("Activity").performClick()

        compose.onNodeWithText("TERMS AND CONDITIONS").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Libraries").assertIsDisplayed()
        assertTrue(!closed, "back from a license returns to the list, not out of the screen")
    }

    @Test
    fun aLicenseTheAppDoesNotCarryIsNamedWithItsAddress() {
        show()

        compose.onNodeWithText("play-services-nearby").performClick()

        compose.onNodeWithText(
            "Android Software Development Kit License, to read at https://developer.android.com/studio/terms.html",
        ).assertIsDisplayed()
    }

    @Test
    fun theNoticesOfEmbeddedCodeSayWhichLibraryCarriesThem() {
        show()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Dagger"))
        compose.onNodeWithText("Dagger").performClick()

        compose.onNodeWithText("In com.google.android.gms:play-services-nearby").assertIsDisplayed()
        compose.onNodeWithText("Second paragraph.").assertIsDisplayed()
    }

    @Test
    fun aTextWrappedForATerminalIsReflowedParagraphByParagraph() {
        val text = "   TERMS AND CONDITIONS\n\n   1. Definitions.\n      \"License\" shall mean\n      the terms.\n \n\nEnd"

        assertEquals(listOf("TERMS AND CONDITIONS", "1. Definitions. \"License\" shall mean the terms.", "End"), paragraphs(text))
    }

    @Test
    fun backFromTheListLeavesTheScreen() {
        show()

        compose.onNodeWithText("Back").performClick()

        assertTrue(closed)
    }
}
