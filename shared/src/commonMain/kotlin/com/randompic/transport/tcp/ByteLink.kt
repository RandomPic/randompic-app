package com.randompic.transport.tcp

/**
 * One TCP connection, as bytes in both directions. Each platform wraps its sockets in it (Java
 * sockets on Android, Network.framework on iOS); tests use an in-memory pair.
 */
interface ByteLink {
    /** Reads up to [length] bytes into [buffer] at [offset]; returns how many, or -1 at the end. */
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int

    suspend fun write(bytes: ByteArray)

    /** Closes both directions. A pending [read] then returns -1 or throws. */
    fun close()
}

/** Reads exactly [count] bytes, or returns null when the link ends first. */
suspend fun ByteLink.readExactly(count: Int): ByteArray? {
    val bytes = ByteArray(count)
    var filled = 0
    while (filled < count) {
        val read = read(bytes, filled, count - filled)
        if (read < 0) return null
        filled += read
    }
    return bytes
}
