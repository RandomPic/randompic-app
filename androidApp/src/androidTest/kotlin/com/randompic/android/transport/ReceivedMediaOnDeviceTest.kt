package com.randompic.android.transport

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.transport.nearby.Assembled
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The assembler's logic is covered on the JVM (`MediaPayloadAssemblerTest`). This checks what only
 * a device shows: received photos land in the app's private cache, and the app reads them back
 * through the `file://` URI it gets, and only what the platform decodes as an image is kept
 * (issue #22).
 */
@RunWith(AndroidJUnit4::class)
class ReceivedMediaOnDeviceTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val assembler = receivedMediaAssembler(app)

    @After
    fun tearDown() = assembler.clear()

    @Test
    fun aReceivedPhotoIsStoredInThePrivateCacheAndReadableThroughItsUri() {
        val photo = encoded(Bitmap.CompressFormat.JPEG)
        assembler.onHeader("m1", payloadId = 7L)

        val bound = assembler.onFileComplete(7L, StreamOf(photo)) as Assembled.Bound

        val uri = Uri.parse(bound.localUri)
        assertEquals("file", uri.scheme)
        assertTrue(File(uri.path!!).canonicalPath.startsWith(app.cacheDir.canonicalPath))
        assertArrayEquals(photo, app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test
    fun clearLeavesNoReceivedPhoto() {
        assembler.onHeader("m1", payloadId = 8L)
        assembler.onFileComplete(8L, StreamOf(encoded(Bitmap.CompressFormat.PNG)))

        assembler.clear()

        assertEquals(0, File(app.cacheDir, "received_media").listFiles()?.size ?: 0)
    }

    @Test
    fun jpegAndPngDecodeAsImages() {
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG)) {
            assertTrue("$format", isDecodableImage(fileWith(encoded(format))))
        }
    }

    @Test
    fun bytesThatAreNotAnImageDoNotDecode() {
        assertFalse(isDecodableImage(fileWith(ByteArray(64 * 1024) { (it % 251).toByte() })))
        assertFalse(isDecodableImage(fileWith(ByteArray(0))))
        assertFalse(isDecodableImage(fileWith("<html>not a photo</html>".encodeToByteArray())))
        // A JPEG cut after its first bytes has no readable size.
        assertFalse(isDecodableImage(fileWith(encoded(Bitmap.CompressFormat.JPEG).copyOf(4))))
    }

    @Test
    fun aReceivedFileThatIsNotAnImageIsRejectedAndDeleted() {
        assembler.onHeader("m2", payloadId = 9L)

        val result = assembler.onFileComplete(9L, StreamOf(ByteArray(4_096) { 7 }))

        assertTrue(result is Assembled.Failed)
        assertEquals(0, File(app.cacheDir, "received_media").listFiles()?.size ?: 0)
    }

    private fun encoded(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    private fun fileWith(bytes: ByteArray): File =
        File.createTempFile("image-check", ".bin", app.cacheDir).apply {
            writeBytes(bytes)
            deleteOnExit()
        }

    private class StreamOf(private val bytes: ByteArray) : StreamIncomingFile {
        override fun openStream() = ByteArrayInputStream(bytes)
        override fun close() = Unit
    }
}
