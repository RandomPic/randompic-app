package com.randompic.android.simulation

import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.fake.FakeTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * This phone's device on the fake network. The fake keeps photos in memory under its own URIs;
 * the screens need files they can decode. So this transport reads the photos it sends from their
 * real URIs (picked photos, or photos received earlier), and stores each photo it receives as a
 * file whose URI it reports instead of the fake one.
 */
class LocalDeviceTransport(
    private val device: FakeTransport,
    private val files: MediaFiles
) : SessionTransport by device {

    override val events: Flow<TransportEvent> = device.events.map { event ->
        if (event !is TransportEvent.MediaReceived) return@map event
        val bytes = device.readReceivedMedia(event.localUri) ?: return@map event
        event.copy(localUri = files.save(event.mediaId, bytes))
    }

    override fun sendMedia(endpointIds: List<String>, mediaId: String, uri: String) {
        if (endpointIds.isEmpty()) return
        // Unreadable: the fake device reports the failure, as a radio would.
        files.read(uri)?.let { device.addLocalMedia(uri, it) }
        device.sendMedia(endpointIds, mediaId, uri)
    }

    override fun clearReceivedMedia() {
        device.clearReceivedMedia()
        files.clear()
    }
}
