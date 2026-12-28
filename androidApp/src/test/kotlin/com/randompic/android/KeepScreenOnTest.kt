package com.randompic.android

import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.game.ProcessViewModels
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** Issue #233: the phone does not sleep while the app is on screen, even when nobody touches it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class KeepScreenOnTest {

    private val activity = Robolectric.buildActivity(MainActivity::class.java)

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        ProcessViewModels.clear()
    }

    @Test
    fun theAppKeepsTheScreenOn() {
        val window = activity.setup().get().window
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
    }
}
