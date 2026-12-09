package com.randompic.android.transport

import com.randompic.transport.contract.ContractPhone
import com.randompic.transport.contract.TransportContractRoom
import com.randompic.transport.contract.TransportContractTest
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.TestScope

/**
 * The contract of ADR 0003 against [NearbySessionTransport] over [FakeNearbyRadio], on the JVM.
 * The suite's sources come from `shared/src/commonTest/.../transport/contract/` (see
 * `androidApp/build.gradle.kts`).
 */
class NearbyContractTest : TransportContractTest() {

    override fun newRoom(scope: TestScope): TransportContractRoom = NearbyRoom(scope)

    private class NearbyRoom(private val scope: TestScope) : TransportContractRoom {
        private val radio = FakeNearbyRadio()
        private val root: File = Files.createTempDirectory("nearby-contract").toFile().apply { deleteOnExit() }

        override fun newPhone(name: String): ContractPhone = NearbyPhone(name)

        override fun holdNextTransfer(from: ContractPhone, to: ContractPhone) =
            radio.holdNextFile((from as NearbyPhone).name, (to as NearbyPhone).name)

        override fun loseLink(a: ContractPhone, b: ContractPhone) =
            radio.loseLink((a as NearbyPhone).name, (b as NearbyPhone).name)

        private inner class NearbyPhone(val name: String) : ContractPhone {
            lateinit var client: FakeNearbyClient
            private var photos = 0

            override val transport = NearbySessionTransport(
                newClient = { listener -> radio.newClient(name)(listener).also { client = it } },
                assembler = MediaPayloadAssembler(File(root, name)) { it.toURI().toString() },
                scope = scope
            )

            override fun addPhoto(bytes: ByteArray): String =
                "content://media/photo/${++photos}".also { client.photos[it] = bytes.copyOf() }

            override fun missingPhotoUri() = "content://media/photo/missing"

            override fun readReceived(localUri: String): ByteArray? =
                File(java.net.URI(localUri)).takeIf { it.isFile }?.readBytes()
        }
    }
}
