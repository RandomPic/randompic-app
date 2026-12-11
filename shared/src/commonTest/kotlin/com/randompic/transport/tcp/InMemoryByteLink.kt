package com.randompic.transport.tcp

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException

/**
 * One end of an in-memory TCP connection, for tests. [written] holds every chunk this end wrote,
 * so a test can read the wire or replay it.
 */
class InMemoryByteLink(
    private val incoming: Channel<ByteArray>,
    private val outgoing: Channel<ByteArray>
) : ByteLink {
    val written = mutableListOf<ByteArray>()
    private var pending = ByteArray(0)

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (pending.isEmpty()) {
            pending = try {
                incoming.receive()
            } catch (e: ClosedReceiveChannelException) {
                return -1
            }
        }
        val count = minOf(length, pending.size)
        pending.copyInto(buffer, offset, 0, count)
        pending = pending.copyOfRange(count, pending.size)
        return count
    }

    override suspend fun write(bytes: ByteArray) {
        written += bytes
        outgoing.send(bytes)
    }

    /** Sends raw bytes to the other end, as a peer that does not follow the protocol would. */
    suspend fun inject(bytes: ByteArray) = outgoing.send(bytes)

    /** The other end then reads the end of the stream. */
    override fun close() {
        outgoing.close()
    }

    companion object {
        fun pair(): Pair<InMemoryByteLink, InMemoryByteLink> {
            val aToB = Channel<ByteArray>(Channel.UNLIMITED)
            val bToA = Channel<ByteArray>(Channel.UNLIMITED)
            return InMemoryByteLink(bToA, aToB) to InMemoryByteLink(aToB, bToA)
        }
    }
}
