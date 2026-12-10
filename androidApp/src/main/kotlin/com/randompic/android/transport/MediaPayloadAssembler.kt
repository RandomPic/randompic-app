package com.randompic.android.transport

import java.io.File
import java.io.InputStream

/** Outcome of storing a completed file payload. */
sealed interface Assembled {
    /** The header arrived first, so the file is already bound to its media id. */
    data class Bound(val mediaId: String, val localUri: String) : Assembled

    /** The file won the race against its header; it is parked until [MediaPayloadAssembler.onHeader]. */
    data class Orphan(val payloadId: Long) : Assembled

    data class Failed(val reason: String) : Assembled
}

/**
 * Binds Nearby file payloads to the media id announced by the preceding
 * [com.randompic.protocol.NetMessage.MediaHeader], and copies them into [directory].
 *
 * A file payload carries no identity of its own, and bytes and files travel apart: the header and
 * the completed file arrive in either order, and both orders must resolve. Copying out of Nearby's
 * download location gives a stable `file://` URI and makes cleanup certain: received photos
 * belong to other people and must not outlive the session.
 *
 * Ported from the prototype with one fix: the file is copied to a staging name first and bound
 * under a lock, so a header that arrives during the copy is no longer lost (the prototype then
 * parked the file as an orphan forever).
 *
 * Thread-safe: headers arrive on the main thread, completed files on a background thread.
 *
 * A received file that [isImage] does not recognize is deleted and reported as
 * [Assembled.Failed] (issue #22): peers may only send photos.
 *
 * @param isImage whether a stored file decodes as an image (`isDecodableImage` on Android).
 * @param uriOf the URI the app can read a stored file at (`Uri.fromFile` on Android).
 */
class MediaPayloadAssembler(
    private val directory: File,
    private val isImage: (File) -> Boolean = { true },
    private val uriOf: (File) -> String
) {
    private val lock = Any()

    /** payloadId -> mediaId, from a header that arrived before its file completed. */
    private val pendingMediaIds = HashMap<Long, String>()

    /** payloadId -> staged file, for a file that completed before its header arrived. */
    private val orphanedFiles = HashMap<Long, File>()

    /** Records a header. Returns the local URI when the matching file has already landed. */
    fun onHeader(mediaId: String, payloadId: Long): String? = synchronized(lock) {
        val staged = orphanedFiles.remove(payloadId)
        if (staged == null) {
            pendingMediaIds[payloadId] = mediaId
            null
        } else {
            bind(staged, mediaId)
        }
    }

    /** The media id announced for [payloadId], if its header came and its file has not completed. */
    fun pendingMediaId(payloadId: Long): String? = synchronized(lock) { pendingMediaIds[payloadId] }

    /** Copies a completed payload into [directory] and binds it if its header is known. */
    fun onFileComplete(payloadId: Long, open: () -> InputStream?): Assembled {
        val staging = File(ensureDirectory(), "pending-$payloadId.bin")
        val copied = runCatching {
            val stream = open() ?: return Assembled.Failed("payload had no readable source")
            stream.use { input -> staging.outputStream().use { output -> input.copyTo(output) } }
        }
        if (copied.isFailure) {
            staging.delete()
            return Assembled.Failed(copied.exceptionOrNull()?.message ?: "copy failed")
        }
        if (!runCatching { isImage(staging) }.getOrDefault(false)) {
            staging.delete()
            return Assembled.Failed("not an image")
        }
        return synchronized(lock) {
            val mediaId = pendingMediaIds.remove(payloadId)
            if (mediaId != null) {
                Assembled.Bound(mediaId, bind(staging, mediaId))
            } else {
                orphanedFiles[payloadId] = staging
                Assembled.Orphan(payloadId)
            }
        }
    }

    /** Drops the bookkeeping of a payload that failed or was cancelled. */
    fun forget(payloadId: Long) = synchronized(lock) {
        pendingMediaIds.remove(payloadId)
        orphanedFiles.remove(payloadId)?.delete()
        Unit
    }

    /** Deletes a bound photo that turned out to be unwanted, given the URI it was bound under. */
    fun discard(localUri: String) {
        directory.listFiles()?.filter { uriOf(it) == localUri }?.forEach { it.delete() }
    }

    /** Deletes every received photo. Personal media must not outlive the session. */
    fun clear() {
        synchronized(lock) {
            pendingMediaIds.clear()
            orphanedFiles.clear()
        }
        directory.listFiles()?.forEach { it.delete() }
    }

    /** Keeps the staged copy if the rename fails, rather than losing the photo. */
    private fun bind(staged: File, mediaId: String): String {
        val destination = File(ensureDirectory(), fileNameFor(mediaId))
        return uriOf(if (staged.renameTo(destination)) destination else staged)
    }

    private fun ensureDirectory(): File = directory.apply { mkdirs() }

    /**
     * A media id comes from a peer: it must neither name a path outside [directory] nor clash with
     * a staging file, hence the escaping and the prefix.
     */
    private fun fileNameFor(mediaId: String): String = "media-" + mediaId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".bin"
}
