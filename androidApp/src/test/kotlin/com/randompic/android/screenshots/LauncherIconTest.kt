package com.randompic.android.screenshots

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.R
import java.io.File
import kotlin.math.abs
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

    /**
     * scripts/render-app-icon.mjs draws the iOS and Play Store icons from these vectors. A vector
     * changed without drawing them again leaves the stores and the iPhone with another picture.
     */
    @Test
    fun theIosAndPlayStoreIconsShowTheLauncherIcon() {
        for ((path, size) in listOf(
            "../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png" to 1024,
            "../store/play/icon-512.png" to 512,
        )) {
            val drawn = requireNotNull(BitmapFactory.decodeFile(File(path).path)) { "$path cannot be read" }
            assertEquals("$path width", size, drawn.width)
            assertEquals("$path height", size, drawn.height)
            val expected = inViewLayers(size)
            var differing = 0
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (channelGap(drawn.getPixel(x, y), expected.getPixel(x, y)) > 24) differing++
                }
            }
            // Only the anti-aliased edges may differ: Chromium and Android do not smooth them alike.
            val share = differing.toDouble() / (size * size)
            assertTrue(
                "$path differs from the launcher icon on ${"%.1f".format(share * 100)} % of its pixels: " +
                    "run node scripts/render-app-icon.mjs",
                share < 0.01,
            )
        }
    }

    /** The background and foreground layers, unmasked, on the 72 dp of 108 that a launcher shows. */
    private fun inViewLayers(size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val full = size * 108 / 72
        val margin = (full - size) / 2
        canvas.translate(-margin.toFloat(), -margin.toFloat())
        for (id in listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
            context.getDrawable(id)!!.apply { setBounds(0, 0, full, full) }.draw(canvas)
        }
        return bitmap
    }

    private fun channelGap(a: Int, b: Int): Int = maxOf(
        abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)),
        abs(Color.blue(a) - Color.blue(b)),
    )

    /** Draws [drawable] on 432 px, as an xxxhdpi launcher masks it (the 72 dp in view of its 108 dp). */
    private fun capture(name: String, drawable: Drawable) {
        val size = 432
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        reportingScreenshotFailure(name) { bitmap.captureRoboImage(referencePath(name)) }
    }
}
