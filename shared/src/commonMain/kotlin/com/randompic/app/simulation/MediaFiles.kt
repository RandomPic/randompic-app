package com.randompic.app.simulation

/** Where a simulated game reads the photos it sends and keeps the ones it receives. */
interface MediaFiles {
    /** The bytes at [uri], or null if unreadable. */
    fun read(uri: String): ByteArray?

    /** Stores a received photo and returns a URI the screens can decode. */
    fun save(mediaId: String, bytes: ByteArray): String

    /** Deletes every photo stored by [save]. */
    fun clear()
}

/** The photos a simulated player offers. */
fun interface SampleImages {
    fun image(playerName: String, playerIndex: Int, photoIndex: Int): ByteArray
}

/** A file name made only of letters, digits, `-` and `_`, whatever the media id holds. */
fun safeFileName(mediaId: String): String =
    mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifEmpty { "_" }
