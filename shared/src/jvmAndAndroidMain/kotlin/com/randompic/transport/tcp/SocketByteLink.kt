package com.randompic.transport.tcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Socket

/** A [ByteLink] over a connected TCP socket, for the JVM test peer and the Android app (issue #44). */
class SocketByteLink(private val socket: Socket) : ByteLink {

    init {
        // Small frames (votes, scores) leave at once instead of waiting for more bytes.
        socket.tcpNoDelay = true
    }

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        withContext(Dispatchers.IO) { socket.getInputStream().read(buffer, offset, length) }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        socket.getOutputStream().write(bytes)
        socket.getOutputStream().flush()
    }

    override fun close() = socket.close()
}
