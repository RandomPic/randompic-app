package com.randompic.android.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.media.PhotoInfo
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The embedded model on a device (issue #36): LiteRT loads it from the APK and classifies photos
 * of any size, one after the other. What it finds on real photos is measured on the test corpus
 * (#77, #79): drawn pictures here only prove that the whole chain runs.
 */
@RunWith(AndroidJUnit4::class)
class LiteRtPhotoClassifierTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val classifier = LiteRtPhotoClassifier(app)
    private val files = mutableListOf<File>()

    @After
    fun tearDown() {
        files.forEach { it.delete() }
    }

    @Test
    fun photosOfAnySizeAreClassifiedOnThePhone() = runBlocking {
        for ((name, width, height) in listOf(Triple("page", 1_240, 1_754), Triple("wide", 4_000, 3_000), Triple("tiny", 64, 48))) {
            val photo = drawnPhoto(name, width, height)

            val found = classifier.classify(PhotoInfo(name, Uri.fromFile(photo).toString(), takenAtMs = null, modifiedAtMs = 0))

            assertTrue("$name: ${found.categories}", classifier.categories.containsAll(found.categories))
        }
    }

    /** A white page with lines of text for "page", a sky over grass otherwise. */
    private fun drawnPhoto(name: String, width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (name == "page") {
            canvas.drawColor(Color.WHITE)
            val ink = Paint().apply { color = Color.BLACK; textSize = 28f }
            var y = 80f
            while (y < height - 80) {
                canvas.drawText("Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod", 80f, y, ink)
                y += 44f
            }
        } else {
            canvas.drawColor(Color.rgb(120, 170, 230))
            canvas.drawRect(0f, height / 2f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.rgb(60, 140, 60) })
        }
        val file = File(app.cacheDir, "classifier-$name.jpg").also { files += it }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return file
    }
}
