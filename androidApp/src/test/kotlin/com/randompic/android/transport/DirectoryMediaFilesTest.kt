package com.randompic.android.transport

import com.randompic.transport.nearby.Assembled
import com.randompic.transport.nearby.MediaPayloadAssembler
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Received photos in a real directory, on the JVM. The binding logic is tested in shared
 * (`MediaPayloadAssemblerTest`); this checks the file operations Android gives it.
 */
class DirectoryMediaFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, "received_media") }
    private val files by lazy { DirectoryMediaFiles(directory) { it.toURI().toString() } }

    private val photo = ByteArray(64 * 1024) { (it % 251).toByte() }

    private class Incoming(private val open: () -> InputStream?) : StreamIncomingFile {
        override fun openStream() = open()
        override fun close() = Unit
    }

    private fun incoming(bytes: ByteArray) = Incoming { ByteArrayInputStream(bytes) }
    private fun storedFiles() = directory.listFiles()?.toList().orEmpty()

    @Test
    fun aCopyLandsInTheDirectoryAndIsReadableThroughItsUri() {
        assertNull(files.copy(incoming(photo), "a.bin"))

        assertEquals(listOf("a.bin"), files.names())
        assertContentEquals(photo, File(URI(files.uriOf("a.bin"))).readBytes())
    }

    @Test
    fun anUnreadablePayloadIsReportedWithoutLeavingAFile() {
        assertEquals("payload had no readable source", files.copy(Incoming { null }, "a.bin"))
        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun aTransferCutMidCopyLeavesNoPartialFile() {
        val cut = object : InputStream() {
            var served = 0
            override fun read(): Int = throw IOException("link dropped")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served++ == 0) return len.coerceAtMost(128)
                throw IOException("link dropped")
            }
        }

        assertEquals("link dropped", files.copy(Incoming { cut }, "a.bin"))
        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun renameReplacesTheDestination() {
        files.copy(incoming(photo), "a.bin")
        files.copy(incoming(byteArrayOf(1)), "b.bin")

        assertTrue(files.rename("a.bin", "b.bin"))

        assertEquals(listOf("b.bin"), files.names())
        assertContentEquals(photo, File(directory, "b.bin").readBytes())
        assertFalse(files.rename("missing.bin", "c.bin"))
    }

    @Test
    fun deleteRemovesTheFile() {
        files.copy(incoming(photo), "a.bin")

        files.delete("a.bin")

        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun theImageCheckSeesTheStoredFile() {
        val checked = DirectoryMediaFiles(directory, isImage = { it.length() == photo.size.toLong() }) { it.toURI().toString() }
        checked.copy(incoming(photo), "a.bin")
        checked.copy(incoming(byteArrayOf(1)), "b.bin")

        assertTrue(checked.isImage("a.bin"))
        assertFalse(checked.isImage("b.bin"))
    }

    @Test
    fun aNameThatIsAPathIsRefused() {
        assertFailsWith<IllegalArgumentException> { files.copy(incoming(photo), "../evil.bin") }
        assertFailsWith<IllegalArgumentException> { files.rename("a.bin", "..") }
        assertEquals(emptyList(), folder.root.listFiles()!!.filter { it.isFile })
    }

    @Test
    fun aMediaIdCannotEscapeTheDirectory() {
        val assembler = MediaPayloadAssembler(files)
        assembler.onHeader("../../../evil", payloadId = 23L)

        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(23L, incoming(photo)))

        assertEquals(directory.canonicalFile, File(URI(result.localUri)).canonicalFile.parentFile)
    }
}
