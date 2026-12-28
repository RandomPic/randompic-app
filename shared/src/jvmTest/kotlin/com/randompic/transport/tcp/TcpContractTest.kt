package com.randompic.transport.tcp

import com.randompic.transport.contract.ContractPhone
import com.randompic.transport.contract.TransportContractRoom
import com.randompic.transport.contract.TransportContractTest
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope

/**
 * The contract of ADR 0003 against the shared transport over [TcpNearbyClient] (issue #44): real
 * handshakes and encryption (JDK), a local network in memory.
 */
class TcpContractTest : TransportContractTest() {

    override fun newRoom(scope: TestScope): TransportContractRoom = TcpRoom(scope)

    private class TcpRoom(private val scope: TestScope) : TransportContractRoom {
        /** Links and read loops: on the test's scheduler, stopped by [close] so the test can end. */
        private val links = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))
        private val lan = InMemoryLan(links)

        override fun close() = links.cancel()

        override fun newPhone(name: String): ContractPhone = TcpPhone(name)

        override fun holdNextTransfer(from: ContractPhone, to: ContractPhone) =
            lan.holdNextTransfer((from as TcpPhone).name, (to as TcpPhone).name)

        override fun loseLink(a: ContractPhone, b: ContractPhone) =
            lan.loseLink((a as TcpPhone).name, (b as TcpPhone).name)

        private inner class TcpPhone(val name: String) : ContractPhone {
            private val platform = lan.platform(name)
            private val files = BufferMediaFiles("received-$name")
            private var photos = 0

            override val transport = NearbySessionTransport(
                newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, links, pingEveryMs = null) },
                assembler = MediaPayloadAssembler(files),
                scope = scope
            )

            override fun addPhoto(bytes: ByteArray): String =
                "content://media/photo/${++photos}".also { platform.photos[it] = bytes.copyOf() }

            override fun missingPhotoUri() = "content://media/photo/missing"

            override fun readReceived(localUri: String): ByteArray? = files.bytesAt(localUri)
        }
    }
}
