@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.session

import com.randompic.model.Session
import com.randompic.protocol.NetMessage
import com.randompic.transport.TransportEvent
import com.randompic.transport.fake.FakeTransport
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * A guest driven by the test, standing in for the client controller (#15): it says Hello once
 * connected, records what the host sends, and answers the host's photo requests.
 */
class ScriptedGuest(
    scope: TestScope,
    val transport: FakeTransport,
    val playerId: String,
    val displayName: String,
    /** False for a guest that connects but never says Hello, as a modified client could. */
    private val sayHello: Boolean = true
) {
    var hostEndpointId: String? = null
        private set

    val events = mutableListOf<TransportEvent>()
    val snapshots = mutableListOf<Session>()
    val byes = mutableListOf<String>()

    /** mediaId -> where this device stored the photo received from the host. */
    val receivedMedia = mutableMapOf<String, String>()

    /** mediaId -> URI of a photo imported on this device. */
    private val localMedia = mutableMapOf<String, String>()

    val session: Session get() = snapshots.last()

    init {
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
            transport.events.collect(::handle)
        }
    }

    /** Asks [host] to connect and confirms the code on this side. The host still has to accept. */
    fun requestToJoin(host: FakeTransport) {
        transport.requestConnection(host.endpointId, displayName)
        transport.acceptConnection(host.endpointId)
    }

    fun importPhoto(mediaId: String, bytes: ByteArray) {
        val uri = "content://$playerId/$mediaId"
        transport.addLocalMedia(uri, bytes)
        localMedia[mediaId] = uri
    }

    fun sendManifest() = toHost(NetMessage.Manifest(localMedia.keys.toList()))

    fun vote(guessedOwnerId: String, elapsedMs: Long = 1_000) =
        toHost(NetMessage.VoteCast(guessedOwnerId, elapsedMs))

    fun toHost(message: NetMessage) = transport.send(checkNotNull(hostEndpointId) { "not connected" }, message)

    private fun handle(event: TransportEvent) {
        events += event
        when (event) {
            is TransportEvent.Connected -> {
                hostEndpointId = event.endpointId
                if (sayHello) transport.send(event.endpointId, NetMessage.Hello(playerId, displayName, isHost = false))
            }
            is TransportEvent.MessageReceived -> when (val message = event.message) {
                is NetMessage.StateSnapshot -> snapshots += message.session
                is NetMessage.Bye -> byes += message.reason
                is NetMessage.RequestMedia ->
                    localMedia[message.mediaId]?.let { transport.sendMedia(listOf(event.endpointId), message.mediaId, it) }
                else -> Unit
            }
            is TransportEvent.MediaReceived -> receivedMedia[event.mediaId] = event.localUri
            else -> Unit
        }
    }
}
