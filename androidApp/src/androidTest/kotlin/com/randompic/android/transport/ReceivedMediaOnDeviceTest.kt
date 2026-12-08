package com.randompic.android.transport

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * The assembler's logic is covered on the JVM (`MediaPayloadAssemblerTest`). This checks what only
 * a device shows: received photos land in the app's private cache, and the app reads them back
 * through the `file://` URI it gets.
 */
@RunWith(AndroidJUnit4::class)
class ReceivedMediaOnDeviceTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val assembler = receivedMediaAssembler(app)

    @After
    fun tearDown() = assembler.clear()

    @Test
    fun aReceivedPhotoIsStoredInThePrivateCacheAndReadableThroughItsUri() {
        val photo = ByteArray(64 * 1024) { (it % 251).toByte() }
        assembler.onHeader("m1", payloadId = 7L)

        val bound = assembler.onFileComplete(7L) { ByteArrayInputStream(photo) } as Assembled.Bound

        val uri = Uri.parse(bound.localUri)
        assertEquals("file", uri.scheme)
        assertTrue(File(uri.path!!).canonicalPath.startsWith(app.cacheDir.canonicalPath))
        assertArrayEquals(photo, app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test
    fun clearLeavesNoReceivedPhoto() {
        assembler.onHeader("m1", payloadId = 8L)
        assembler.onFileComplete(8L) { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }

        assembler.clear()

        assertEquals(0, File(app.cacheDir, "received_media").listFiles()?.size ?: 0)
    }
}
