package com.randompic.android.simulation

import android.content.Context
import androidx.core.net.toUri
import java.io.File

/** Where a simulated game reads the photos it sends and keeps the ones it receives. */
interface MediaFiles {
    /** The bytes at [uri] (`content:` or `file:`), or null if unreadable. */
    fun read(uri: String): ByteArray?

    /** Stores a received photo and returns a URI the screens can decode. */
    fun save(mediaId: String, bytes: ByteArray): String

    /** Deletes every photo stored by [save]. */
    fun clear()
}

/**
 * Received photos go to a folder of the app's cache, emptied when the session ends. Debug builds
 * only: the work is small (sample photos) and runs on the main thread with the fake network.
 */
class CacheMediaFiles(private val context: Context) : MediaFiles {

    private val folder get() = File(context.cacheDir, "simulated-game")

    override fun read(uri: String): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
    }.getOrNull()

    override fun save(mediaId: String, bytes: ByteArray): String {
        val file = File(folder.apply { mkdirs() }, safeFileName(mediaId))
        file.writeBytes(bytes)
        return file.toUri().toString()
    }

    override fun clear() {
        folder.deleteRecursively()
    }
}

/** A file name made only of letters, digits, `-` and `_`, whatever the media id holds. */
internal fun safeFileName(mediaId: String): String =
    mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifEmpty { "_" }
