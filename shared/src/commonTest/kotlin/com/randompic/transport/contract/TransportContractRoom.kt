package com.randompic.transport.contract

import com.randompic.transport.SessionTransport
import kotlinx.coroutines.test.TestScope

/**
 * What [TransportContractTest] needs from one implementation of [SessionTransport]: phones in
 * the same room, their photos, and the two faults the contract speaks of. Each implementation
 * provides one, built over its simulated radio. The room must run on the [TestScope] it was
 * created with, so that `advanceUntilIdle()` delivers everything in flight.
 *
 * This file and [TransportContractTest] depend on nothing but `com.randompic.transport` and
 * `com.randompic.protocol`, so that another module can compile them as they are.
 */
interface TransportContractRoom {

    /** A new phone in the room, not advertising nor discovering yet. [name] is a label for the harness. */
    fun newPhone(name: String): ContractPhone

    /**
     * Makes the next file from [from] to [to] stay in flight, neither delivered nor failed, until
     * one side leaves or the link is lost. A transport whose transfers already take virtual time
     * can leave this empty, as long as the transfer is still running when the test acts next
     * without advancing time.
     */
    fun holdNextTransfer(from: ContractPhone, to: ContractPhone)

    /** Loses the link between [a] and [b], as when a player walks out of range. */
    fun loseLink(a: ContractPhone, b: ContractPhone)

    /** Stops what the room still runs after a test, such as the read loops of open connections. */
    fun close() {}
}

/** One phone of a [TransportContractRoom]. */
interface ContractPhone {
    val transport: SessionTransport

    /** Puts a photo on this phone and returns the URI to pass to [SessionTransport.sendMedia]. */
    fun addPhoto(bytes: ByteArray): String

    /** A URI that [SessionTransport.sendMedia] cannot read on this phone. */
    fun missingPhotoUri(): String

    /** The bytes of a received photo at [localUri], or null when there is none (or no longer). */
    fun readReceived(localUri: String): ByteArray?
}
