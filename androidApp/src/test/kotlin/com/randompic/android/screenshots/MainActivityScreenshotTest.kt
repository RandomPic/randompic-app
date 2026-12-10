package com.randompic.android.screenshots

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real activity, launched on the JVM: it opens on the start screen (issue #75). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class MainActivityScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun theAppOpensOnTheStartScreen() {
        compose.onNodeWithText("HOST GAME").assertIsDisplayed()
        compose.onNodeWithText("JOIN GAME").assertIsDisplayed()
        reportingScreenshotFailure("main_activity_start") {
            compose.onRoot().captureRoboImage(referencePath("main_activity_start"))
        }
    }
}
