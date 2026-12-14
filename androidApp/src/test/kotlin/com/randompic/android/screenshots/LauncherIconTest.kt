package com.randompic.android.screenshots

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The launcher icon (issue #54): the app declares its adaptive icon, with the three layers every
 * launcher reads, and the captures show what the home screen draws, themed icon included.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class LauncherIconTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theAppDeclaresItsAdaptiveIcon() {
        assertEquals(R.mipmap.ic_launcher, context.applicationInfo.icon)
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = context.getDrawable(id)
            assertTrue("$id is not an adaptive icon", icon is AdaptiveIconDrawable)
            icon as AdaptiveIconDrawable
            assertNotNull(icon.background)
            assertNotNull(icon.foreground)
            // Without it, Android 13 and later show the full-colour icon among the themed ones.
            assertNotNull(icon.monochrome)
        }
    }

    @Test
    fun theIconAsTheLauncherDrawsIt() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        capture("launcher_icon", icon)
    }

    @Test
    fun theThemedIconKeepsTheQuestionMark() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        // A themed launcher paints the alpha of this layer in colours of the wallpaper, here a blue.
        val mark = icon.monochrome!!.mutate().apply { setTint(0xFF0B2A5C.toInt()) }
        capture("launcher_icon_themed", AdaptiveIconDrawable(ColorDrawable(0xFFD6E3FF.toInt()), mark))
    }

    /** Draws [drawable] on 432 px, as an xxxhdpi launcher masks it (the 72 dp in view of its 108 dp). */
    private fun capture(name: String, drawable: Drawable) {
        val size = 432
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        reportingScreenshotFailure(name) { bitmap.captureRoboImage(referencePath(name)) }
    }
}
