package com.randompic.android.transport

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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The prototype's `MediaPayloadAssemblerTest`, on the JVM with real files. */
class MediaPayloadAssemblerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, "received_media") }
    private val assembler by lazy { MediaPayloadAssembler(directory) { it.toURI().toString() } }

    private val photo = ByteArray(64 * 1024) { (it % 251).toByte() }

    private fun source(bytes: ByteArray): () -> InputStream = { ByteArrayInputStream(bytes) }
    private fun fileAt(uri: String) = File(URI(uri))
    private fun storedFiles() = directory.listFiles()?.toList().orEmpty()

    @Test
    fun headerBeforeFileBindsAtOnce() {
        assertNull(assembler.onHeader("m1", payloadId = 7L))

        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(7L, source(photo)))

        assertEquals("m1", result.mediaId)
        assertContentEquals(photo, fileAt(result.localUri).readBytes())
    }

    @Test
    fun fileBeforeHeaderIsParkedThenClaimed() {
        assertIs<Assembled.Orphan>(assembler.onFileComplete(9L, source(photo)))

        val uri = assembler.onHeader("m2", payloadId = 9L)!!

        assertContentEquals(photo, fileAt(uri).readBytes())
        assertTrue(fileAt(uri).name.contains("m2"))
        assertFalse(File(directory, "pending-9.bin").exists())
    }

    @Test
    fun aHeaderArrivingDuringTheCopyIsNotLost() {
        // The prototype read the header before copying: a header landing meanwhile parked the
        // file as an orphan that nothing would ever claim.
        val result = assembler.onFileComplete(11L) {
            assertNull(assembler.onHeader("m3", payloadId = 11L))
            ByteArrayInputStream(photo)
        }

        assertEquals("m3", assertIs<Assembled.Bound>(result).mediaId)
    }

    @Test
    fun twoTransfersCompletingOutOfOrderDoNotCrossOver() {
        val first = ByteArray(2048) { 1 }
        val second = ByteArray(2048) { 2 }
        assembler.onHeader("roundA", payloadId = 100L)
        assembler.onHeader("roundB", payloadId = 200L)

        val b = assertIs<Assembled.Bound>(assembler.onFileComplete(200L, source(second)))
        val a = assertIs<Assembled.Bound>(assembler.onFileComplete(100L, source(first)))

        assertEquals("roundB" to "roundA", b.mediaId to a.mediaId)
        assertContentEquals(second, fileAt(b.localUri).readBytes())
        assertContentEquals(first, fileAt(a.localUri).readBytes())
    }

    @Test
    fun anUnreadablePayloadFailsWithoutLeavingAFile() {
        assertIs<Assembled.Failed>(assembler.onFileComplete(13L) { null })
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
        assembler.onHeader("m4", payloadId = 15L)

        assertIs<Assembled.Failed>(assembler.onFileComplete(15L) { cut })
        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun forgetDiscardsAParkedFile() {
        assembler.onFileComplete(17L, source(photo))
        assembler.forget(17L)

        assertEquals(emptyList(), storedFiles())
        assertNull(assembler.onHeader("m5", 17L))
    }

    @Test
    fun clearDeletesEveryReceivedPhoto() {
        assembler.onHeader("m6", 21L)
        assembler.onFileComplete(21L, source(photo))
        assembler.onFileComplete(22L, source(photo))
        assertEquals(2, storedFiles().size)

        assembler.clear()

        assertEquals(emptyList(), storedFiles())
        assertNull(assembler.onHeader("m7", 22L))
    }

    @Test
    fun aMediaIdCannotEscapeTheDirectory() {
        assembler.onHeader("../../../evil", payloadId = 23L)
        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(23L, source(photo)))

        assertEquals(directory.canonicalFile, fileAt(result.localUri).canonicalFile.parentFile)
    }

    @Test
    fun aMediaIdCannotOverwriteAnotherTransferStagingFile() {
        // A peer picks media ids: one named like a staging file must not clobber a transfer in flight.
        assembler.onFileComplete(30L, source(photo)) // parked as an orphan
        assembler.onHeader("pending-30", payloadId = 31L)
        assembler.onFileComplete(31L, source(byteArrayOf(1)))

        val claimed = assembler.onHeader("m8", payloadId = 30L)!!
        assertContentEquals(photo, fileAt(claimed).readBytes())
    }

    @Test
    fun aFileThatIsNotAnImageIsDeletedAndFails() {
        val strict = MediaPayloadAssembler(directory, uriOf = { it.toURI().toString() }, isImage = { false })
        strict.onHeader("m9", payloadId = 40L)

        val result = assertIs<Assembled.Failed>(strict.onFileComplete(40L, source(photo)))

        assertEquals("not an image", result.reason)
        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun anImageCheckThatThrowsCountsAsNotAnImage() {
        val broken = MediaPayloadAssembler(directory, uriOf = { it.toURI().toString() }, isImage = { error("decoder crashed") })

        assertIs<Assembled.Failed>(broken.onFileComplete(41L, source(photo)))
        assertEquals(emptyList(), storedFiles())
    }

    @Test
    fun anImageIsKept() {
        val checked = MediaPayloadAssembler(directory, uriOf = { it.toURI().toString() }, isImage = { it.length() == photo.size.toLong() })
        checked.onHeader("m10", payloadId = 42L)

        assertIs<Assembled.Bound>(checked.onFileComplete(42L, source(photo)))
    }
}
