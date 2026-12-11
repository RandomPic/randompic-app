package com.randompic.transport.nearby

/** Outcome of storing a completed file payload. */
sealed interface Assembled {
    /** The header arrived first, so the file is already bound to its media id. */
    data class Bound(val mediaId: String, val localUri: String) : Assembled

    /** The file won the race against its header; it is parked until [MediaPayloadAssembler.onHeader]. */
    data class Orphan(val payloadId: Long) : Assembled

    data class Failed(val reason: String) : Assembled
}

/**
 * The private directory where received photos are stored, as each app reaches its files. Names
 * are plain file names chosen by [MediaPayloadAssembler], never paths.
 *
 * Received photos belong to other people: the directory must be private to the app and kept out
 * of backups and of the photo library.
 */
interface ReceivedMediaFiles {
    /**
     * Copies the bytes of the completed [file] to [name], replacing any file there. Returns null
     * once copied, or why it could not be; a failed copy leaves no file behind.
     */
    fun copy(file: IncomingFile, name: String): String?

    /** Whether [name] decodes as an image the platform can show (issue #22). */
    fun isImage(name: String): Boolean

    /** Renames [from] to [to], replacing [to]. False when the platform refused. */
    fun rename(from: String, to: String): Boolean

    fun delete(name: String)

    /** The names of every file in the directory. */
    fun names(): List<String>

    /** The URI the app reads [name] at. */
    fun uriOf(name: String): String
}

/**
 * Binds Nearby file payloads to the media id announced by the preceding
 * [com.randompic.protocol.NetMessage.MediaHeader], and copies them into [files].
 *
 * A file payload carries no identity of its own, and bytes and files travel apart: the header and
 * the completed file arrive in either order, and both orders must resolve. Copying out of Nearby's
 * download location gives a stable URI and makes cleanup certain: received photos belong to other
 * people and must not outlive the session.
 *
 * Ported from the prototype with one fix: the file is copied to a staging name first and bound
 * under a lock, so a header that arrives during the copy is no longer lost (the prototype then
 * parked the file as an orphan forever).
 *
 * Thread-safe: headers arrive on Nearby's thread, completed files on a background thread.
 *
 * A received file that [ReceivedMediaFiles.isImage] does not recognize is deleted and reported as
 * [Assembled.Failed] (issue #22): peers may only send photos.
 */
class MediaPayloadAssembler(private val files: ReceivedMediaFiles) {

    private val lock = newReentrantLock()

    /** payloadId -> mediaId, from a header that arrived before its file completed. */
    private val pendingMediaIds = HashMap<Long, String>()

    /** payloadId -> staged file name, for a file that completed before its header arrived. */
    private val orphanedFiles = HashMap<Long, String>()

    /** Records a header. Returns the local URI when the matching file has already landed. */
    fun onHeader(mediaId: String, payloadId: Long): String? = lock.withLock {
        val staged = orphanedFiles.remove(payloadId)
        if (staged == null) {
            pendingMediaIds[payloadId] = mediaId
            null
        } else {
            bind(staged, mediaId)
        }
    }

    /** The media id announced for [payloadId], if its header came and its file has not completed. */
    fun pendingMediaId(payloadId: Long): String? = lock.withLock { pendingMediaIds[payloadId] }

    /** Copies a completed payload into [files] and binds it if its header is known. */
    fun onFileComplete(payloadId: Long, file: IncomingFile): Assembled {
        val staging = "pending-$payloadId.bin"
        val failure = runCatching { files.copy(file, staging) }.getOrElse { it.message ?: "copy failed" }
        if (failure != null) {
            files.delete(staging)
            return Assembled.Failed(failure)
        }
        if (!runCatching { files.isImage(staging) }.getOrDefault(false)) {
            files.delete(staging)
            return Assembled.Failed("not an image")
        }
        return lock.withLock {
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
    fun forget(payloadId: Long) = lock.withLock {
        pendingMediaIds.remove(payloadId)
        orphanedFiles.remove(payloadId)?.let(files::delete)
        Unit
    }

    /** Deletes a bound photo that turned out to be unwanted, given the URI it was bound under. */
    fun discard(localUri: String) {
        files.names().filter { files.uriOf(it) == localUri }.forEach(files::delete)
    }

    /** Deletes every received photo. Personal media must not outlive the session. */
    fun clear() {
        lock.withLock {
            pendingMediaIds.clear()
            orphanedFiles.clear()
        }
        files.names().forEach(files::delete)
    }

    /** Keeps the staged copy if the rename fails, rather than losing the photo. */
    private fun bind(staged: String, mediaId: String): String {
        val destination = fileNameFor(mediaId)
        return files.uriOf(if (files.rename(staged, destination)) destination else staged)
    }

    /**
     * A media id comes from a peer: it must neither name a path outside the directory nor clash
     * with a staging file, hence the escaping and the prefix.
     */
    private fun fileNameFor(mediaId: String): String = "media-" + mediaId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".bin"
}
