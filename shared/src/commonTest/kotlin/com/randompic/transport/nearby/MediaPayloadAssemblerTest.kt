package com.randompic.transport.nearby

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The prototype's `MediaPayloadAssemblerTest`, over files kept in memory. */
class MediaPayloadAssemblerTest {

    private val files = InMemoryMediaFiles()
    private val assembler = MediaPayloadAssembler(files)

    private val photo = ByteArray(64 * 1024) { (it % 251).toByte() }

    private fun incoming(bytes: ByteArray) = FakeIncomingFile(bytes)

    @Test
    fun headerBeforeFileBindsAtOnce() {
        assertNull(assembler.onHeader("m1", payloadId = 7L))

        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(7L, incoming(photo)))

        assertEquals("m1", result.mediaId)
        assertContentEquals(photo, files.bytesAt(result.localUri))
    }

    @Test
    fun fileBeforeHeaderIsParkedThenClaimed() {
        assertIs<Assembled.Orphan>(assembler.onFileComplete(9L, incoming(photo)))

        val uri = assembler.onHeader("m2", payloadId = 9L)!!

        assertContentEquals(photo, files.bytesAt(uri))
        assertTrue(uri.contains("m2"))
        assertEquals(listOf("media-m2.bin"), files.names())
    }

    @Test
    fun aHeaderArrivingDuringTheCopyIsNotLost() {
        // The prototype read the header before copying: a header landing meanwhile parked the
        // file as an orphan that nothing would ever claim.
        files.onCopy = { assertNull(assembler.onHeader("m3", payloadId = 11L)) }

        val result = assembler.onFileComplete(11L, incoming(photo))

        assertEquals("m3", assertIs<Assembled.Bound>(result).mediaId)
    }

    @Test
    fun twoTransfersCompletingOutOfOrderDoNotCrossOver() {
        val first = ByteArray(2048) { 1 }
        val second = ByteArray(2048) { 2 }
        assembler.onHeader("roundA", payloadId = 100L)
        assembler.onHeader("roundB", payloadId = 200L)

        val b = assertIs<Assembled.Bound>(assembler.onFileComplete(200L, incoming(second)))
        val a = assertIs<Assembled.Bound>(assembler.onFileComplete(100L, incoming(first)))

        assertEquals("roundB" to "roundA", b.mediaId to a.mediaId)
        assertContentEquals(second, files.bytesAt(b.localUri))
        assertContentEquals(first, files.bytesAt(a.localUri))
    }

    @Test
    fun anUnreadablePayloadFailsWithoutLeavingAFile() {
        assertIs<Assembled.Failed>(assembler.onFileComplete(13L, FakeIncomingFile(null)))
        assertEquals(emptyList(), files.names())
    }

    @Test
    fun aTransferCutMidCopyLeavesNoPartialFile() {
        assembler.onHeader("m4", payloadId = 15L)

        val result = assertIs<Assembled.Failed>(assembler.onFileComplete(15L, FakeIncomingFile(photo, cutAfter = 128)))

        assertEquals("link dropped", result.reason)
        assertEquals(emptyList(), files.names())
    }

    @Test
    fun forgetDiscardsAParkedFile() {
        assembler.onFileComplete(17L, incoming(photo))
        assembler.forget(17L)

        assertEquals(emptyList(), files.names())
        assertNull(assembler.onHeader("m5", 17L))
    }

    @Test
    fun clearDeletesEveryReceivedPhoto() {
        assembler.onHeader("m6", 21L)
        assembler.onFileComplete(21L, incoming(photo))
        assembler.onFileComplete(22L, incoming(photo))
        assertEquals(2, files.names().size)

        assembler.clear()

        assertEquals(emptyList(), files.names())
        assertNull(assembler.onHeader("m7", 22L))
    }

    @Test
    fun discardDeletesOnlyTheGivenPhoto() {
        assembler.onHeader("m11", 24L)
        assembler.onHeader("m12", 25L)
        val kept = assertIs<Assembled.Bound>(assembler.onFileComplete(24L, incoming(photo))).localUri
        val dropped = assertIs<Assembled.Bound>(assembler.onFileComplete(25L, incoming(photo))).localUri

        assembler.discard(dropped)

        assertNull(files.bytesAt(dropped))
        assertContentEquals(photo, files.bytesAt(kept))
    }

    @Test
    fun aMediaIdCannotEscapeTheDirectory() {
        // InMemoryMediaFiles refuses any name that is a path, as a directory must.
        assembler.onHeader("../../../evil", payloadId = 23L)

        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(23L, incoming(photo)))

        assertEquals(listOf("media-.._.._.._evil.bin"), files.names())
        assertContentEquals(photo, files.bytesAt(result.localUri))
    }

    @Test
    fun aMediaIdCannotOverwriteAnotherTransferStagingFile() {
        // A peer picks media ids: one named like a staging file must not clobber a transfer in flight.
        assembler.onFileComplete(30L, incoming(photo)) // parked as an orphan
        assembler.onHeader("pending-30", payloadId = 31L)
        assembler.onFileComplete(31L, incoming(byteArrayOf(1)))

        val claimed = assembler.onHeader("m8", payloadId = 30L)!!
        assertContentEquals(photo, files.bytesAt(claimed))
    }

    @Test
    fun aRefusedRenameKeepsThePhotoUnderItsStagingName() {
        files.refuseRenames = true
        assembler.onHeader("m13", payloadId = 32L)

        val result = assertIs<Assembled.Bound>(assembler.onFileComplete(32L, incoming(photo)))

        assertEquals(files.uriOf("pending-32.bin"), result.localUri)
        assertContentEquals(photo, files.bytesAt(result.localUri))
    }

    @Test
    fun aFileThatIsNotAnImageIsDeletedAndFails() {
        files.imageCheck = { false }
        assembler.onHeader("m9", payloadId = 40L)

        val result = assertIs<Assembled.Failed>(assembler.onFileComplete(40L, incoming(photo)))

        assertEquals("not an image", result.reason)
        assertEquals(emptyList(), files.names())
    }

    @Test
    fun anImageCheckThatThrowsCountsAsNotAnImage() {
        files.imageCheck = { error("decoder crashed") }

        assertIs<Assembled.Failed>(assembler.onFileComplete(41L, incoming(photo)))
        assertEquals(emptyList(), files.names())
    }

    @Test
    fun anImageIsKept() {
        files.imageCheck = { it.size == photo.size }
        assembler.onHeader("m10", payloadId = 42L)

        assertIs<Assembled.Bound>(assembler.onFileComplete(42L, incoming(photo)))
    }
}
