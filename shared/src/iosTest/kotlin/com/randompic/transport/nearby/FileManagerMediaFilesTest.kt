package com.randompic.transport.nearby

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.posix.memcpy
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Received photos in a real directory of the iOS sandbox, on the simulator. The binding logic is
 * tested in commonTest (`MediaPayloadAssemblerTest`); this checks the file operations iOS gives it.
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalEncodingApi::class)
class FileManagerMediaFilesTest {

    private val fileManager = NSFileManager.defaultManager
    private val root = NSTemporaryDirectory() + "randompic-test-" + NSUUID().UUIDString
    private val directory = "$root/received_media"
    private val files = FileManagerMediaFiles(directory)

    /** A 2×2 PNG. */
    private val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEUlEQVR4nGP4z8AARAxg8j8AG/ID/fPnS7EAAAAASUVORK5CYII=")

    private class Incoming(override val path: String) : LocalIncomingFile {
        override fun close() = Unit
    }

    private fun downloaded(bytes: ByteArray): Incoming {
        fileManager.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)
        val path = "$root/download-" + NSUUID().UUIDString
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        assertTrue(fileManager.createFileAtPath(path, contents = data, attributes = null))
        return Incoming(path)
    }

    private fun bytesAt(path: String): ByteArray? {
        val data = fileManager.contentsAtPath(path) ?: return null
        return ByteArray(data.length.toInt()).also { bytes ->
            if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        }
    }

    @AfterTest
    fun tearDown() {
        fileManager.removeItemAtPath(root, error = null)
    }

    @Test
    fun aCopyLandsInTheDirectoryAndItsUriIsAFileUrl() {
        assertNull(files.copy(downloaded(png), "a.bin"))

        assertEquals(listOf("a.bin"), files.names())
        assertContentEquals(png, bytesAt("$directory/a.bin"))
        assertTrue(files.uriOf("a.bin").startsWith("file://"))
        assertTrue(files.uriOf("a.bin").endsWith("/received_media/a.bin"))
    }

    @Test
    fun aFileThatIsGoneIsReportedWithoutLeavingAFile() {
        assertEquals("copy failed", files.copy(Incoming("$root/never-downloaded"), "a.bin"))
        assertEquals(emptyList(), files.names())
    }

    @Test
    fun anIncomingFileWithoutAPathCannotBeRead() {
        val other = object : IncomingFile {
            override fun close() = Unit
        }
        assertEquals("payload had no readable source", files.copy(other, "a.bin"))
    }

    @Test
    fun renameReplacesTheDestination() {
        files.copy(downloaded(png), "a.bin")
        files.copy(downloaded(byteArrayOf(1)), "b.bin")

        assertTrue(files.rename("a.bin", "b.bin"))

        assertEquals(listOf("b.bin"), files.names())
        assertContentEquals(png, bytesAt("$directory/b.bin"))
        assertFalse(files.rename("missing.bin", "c.bin"))
    }

    @Test
    fun deleteRemovesTheFile() {
        files.copy(downloaded(png), "a.bin")

        files.delete("a.bin")

        assertEquals(emptyList(), files.names())
    }

    @Test
    fun aPngIsAnImageAndOtherBytesAreNot() {
        files.copy(downloaded(png), "photo.bin")
        files.copy(downloaded(ByteArray(4096) { 7 }), "noise.bin")
        files.copy(downloaded("<html>not a photo</html>".encodeToByteArray()), "page.bin")

        assertTrue(files.isImage("photo.bin"))
        assertFalse(files.isImage("noise.bin"))
        assertFalse(files.isImage("page.bin"))
    }

    @Test
    fun aNameThatIsAPathIsRefused() {
        assertFailsWith<IllegalArgumentException> { files.copy(downloaded(png), "../evil.bin") }
        assertFailsWith<IllegalArgumentException> { files.rename("a.bin", "..") }
    }

    @Test
    fun aReceivedPhotoIsBoundThroughTheAssembler() {
        val assembler = MediaPayloadAssembler(files)
        assembler.onHeader("../../evil", payloadId = 7L)

        val bound = assertIs<Assembled.Bound>(assembler.onFileComplete(7L, downloaded(png)))

        assertEquals(listOf("media-.._.._evil.bin"), files.names())
        assertTrue(bound.localUri.endsWith("/received_media/media-.._.._evil.bin"))
        assembler.clear()
        assertEquals(emptyList(), files.names())
    }
}
