package com.randompic.android.game

import android.content.Context
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.LOCAL_WIFI_TAG
import com.randompic.android.ui.SimulatedGameEntry
import com.randompic.android.ui.theme.RandomPicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The debug builds' switch between Nearby and the local Wi-Fi for the real games (issue #231). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LocalWifiGamesTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun realGamesGoOverNearbyUntilTheTesterFlipsTheSwitch() {
        assertFalse(LocalWifiChoice(context).chosen)
        compose.setContent { RandomPicTheme { SimulatedGameEntry(enabled = true, onStart = {}) } }
        val switch = compose.onNodeWithTag(LOCAL_WIFI_TAG)

        switch.assertIsOff().performClick().assertIsOn()
        assertTrue(LocalWifiChoice(context).chosen, "kept for the next launch")

        switch.performClick().assertIsOff()
        assertFalse(LocalWifiChoice(context).chosen)
    }
}
