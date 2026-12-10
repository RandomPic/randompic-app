package com.randompic.android.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Audit S5 on a device: a camera photo with GPS, camera model and date comes out of the preparer
 * as a smaller JPEG, upright, with no metadata left, in the app's private cache.
 */
@RunWith(AndroidJUnit4::class)
class AndroidMediaPreparerTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val preparer = AndroidMediaPreparer(app)
    private val sources = mutableListOf<File>()

    @After
    fun tearDown() {
        preparer.clear()
        sources.forEach { it.delete() }
    }

    @Test
    fun aCameraPhotoComesOutSmallerUprightAndWithoutMetadata() = runBlocking {
        // 3200 x 2400, left half red and right half blue, stored sideways (EXIF: rotate 90). The
        // noise of the bottom right corner lands on the left edge once upright, away from the
        // pixels checked below.
        val source = cameraPhoto(3_200, 2_400, ExifInterface.ORIENTATION_ROTATE_90)

        val prepared = preparer.prepare(Uri.fromFile(source).toString()).preparedFile()

        assertTrue(prepared.canonicalPath.startsWith(app.cacheDir.canonicalPath))
        val exif = ExifInterface(prepared.path)
        assertNull("GPS latitude", exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull("camera model", exif.getAttribute(ExifInterface.TAG_MODEL))
        assertNull("camera make", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNull("date", exif.getAttribute(ExifInterface.TAG_DATETIME))
        assertNull("date taken", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        assertTrue("orientation $orientation", orientation == ExifInterface.ORIENTATION_UNDEFINED || orientation == ExifInterface.ORIENTATION_NORMAL)

        val bitmap = BitmapFactory.decodeFile(prepared.path)
        assertEquals("width, upright", 1_200, bitmap.width)
        assertEquals("height, upright", 1_600, bitmap.height)
        // Turned a quarter clockwise: the red left half is now on top.
        assertRedish(bitmap.getPixel(600, 200))
        assertBlueish(bitmap.getPixel(600, 1_400))
    }

    @Test
    fun aSmallPhotoKeepsItsSizeAndLosesItsMetadata() = runBlocking {
        val source = cameraPhoto(640, 480, ExifInterface.ORIENTATION_NORMAL)

        val prepared = preparer.prepare(Uri.fromFile(source).toString()).preparedFile()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(prepared.path, bounds)
        assertEquals(640 to 480, bounds.outWidth to bounds.outHeight)
        assertNull(ExifInterface(prepared.path).getAttribute(ExifInterface.TAG_MODEL))
    }

    @Test
    fun somethingThatIsNotAPhotoIsNotPrepared() = runBlocking {
        val notAPhoto = File(app.cacheDir, "not-a-photo.jpg").apply { writeText("hello") }.also { sources += it }

        assertNull(preparer.prepare(Uri.fromFile(notAPhoto).toString()))
        assertNull(preparer.prepare(Uri.fromFile(File(app.cacheDir, "missing.jpg")).toString()))
    }

    @Test
    fun clearDeletesEveryPreparedCopy() = runBlocking {
        val prepared = preparer.prepare(Uri.fromFile(cameraPhoto(400, 300, ExifInterface.ORIENTATION_NORMAL)).toString()).preparedFile()
        assertTrue(prepared.exists())

        preparer.clear()

        assertTrue(prepared.parentFile!!.listFiles().isNullOrEmpty())
    }

    /** A JPEG as a camera writes it: GPS position, camera make and model, date, orientation. */
    private fun cameraPhoto(width: Int, height: Int, orientation: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
        }
        // Noise in the bottom quarter of the blue half, as a real photo has: two flat colors
        // compress to a few hundred bytes, and Android 8's ExifInterface cannot read or write a
        // file under 5,000 bytes.
        val noise = Random(width * 31 + height)
        val noiseWidth = width / 2
        val noiseHeight = height / 4
        val pixels = IntArray(noiseWidth * noiseHeight) { noise.nextInt() or 0xFF000000.toInt() }
        bitmap.setPixels(pixels, 0, noiseWidth, width - noiseWidth, height - noiseHeight, noiseWidth, noiseHeight)
        val file = File.createTempFile("camera", ".jpg", app.cacheDir).also { sources += it }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,51/1,24/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "2/1,21/1,3/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_MAKE, "TestMaker")
            setAttribute(ExifInterface.TAG_MODEL, "TestPhone 9")
            setAttribute(ExifInterface.TAG_DATETIME, "2026:12:10 21:30:00")
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:10 21:30:00")
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        // The source really carries the metadata the preparer must drop.
        assertNotNull(ExifInterface(file.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        return file
    }

    private fun String?.preparedFile(): File = File(Uri.parse(checkNotNull(this) { "the photo was not prepared" }).path!!)

    private fun assertRedish(pixel: Int) =
        assertTrue("expected red, got ${Integer.toHexString(pixel)}", Color.red(pixel) > 200 && Color.blue(pixel) < 60)

    private fun assertBlueish(pixel: Int) =
        assertTrue("expected blue, got ${Integer.toHexString(pixel)}", Color.blue(pixel) > 200 && Color.red(pixel) < 60)
}
