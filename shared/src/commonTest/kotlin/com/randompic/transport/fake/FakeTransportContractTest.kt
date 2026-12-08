package com.randompic.transport.fake

import com.randompic.transport.contract.ContractPhone
import com.randompic.transport.contract.TransportContractRoom
import com.randompic.transport.contract.TransportContractTest
import kotlin.random.Random
import kotlinx.coroutines.test.TestScope

/** The contract of ADR 0003 against [FakeNetwork]. */
class FakeTransportContractTest : TransportContractTest() {

    override fun newRoom(scope: TestScope): TransportContractRoom = FakeRoom(FakeNetwork(scope, Random(1)))

    private class FakeRoom(private val network: FakeNetwork) : TransportContractRoom {
        private val phones = mutableMapOf<ContractPhone, FakeTransport>()

        override fun newPhone(name: String): ContractPhone {
            val device = network.newDevice()
            return FakePhone(device).also { phones[it] = device }
        }

        // Files already take virtual time on FakeNetwork: one is in flight until time advances.
        override fun holdNextTransfer(from: ContractPhone, to: ContractPhone) = Unit

        override fun loseLink(a: ContractPhone, b: ContractPhone) = network.cut(phones.getValue(a), phones.getValue(b))
    }

    private class FakePhone(override val transport: FakeTransport) : ContractPhone {
        private var photos = 0

        override fun addPhoto(bytes: ByteArray): String =
            "content://media/photo/${++photos}".also { transport.addLocalMedia(it, bytes) }

        override fun missingPhotoUri() = "content://media/photo/missing"

        override fun readReceived(localUri: String): ByteArray? = transport.readReceivedMedia(localUri)
    }
}
