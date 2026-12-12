package com.randompic.android.transport

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import com.randompic.transport.nearby.ConnectionOutcome
import com.randompic.transport.nearby.NearbyClient
import com.randompic.transport.nearby.NearbyListener
import com.randompic.transport.nearby.NearbyStrategy
import com.randompic.transport.nearby.OutgoingFile
import com.randompic.transport.nearby.TransferStatus
import java.io.File
import java.io.InputStream

private const val TAG = "NearbyTransport"

/**
 * [NearbyClient] over Google Play services' Nearby Connections. A one-to-one translation with no
 * logic of its own: the logic lives in shared's `NearbySessionTransport`, which is tested on the JVM. What
 * is here is checked by the instrumented tests (permissions, reading photos, Nearby accepting our
 * parameters); a real connection needs two phones.
 */
class GmsNearbyClient(
    private val context: Context,
    private val listener: NearbyListener
) : NearbyClient {

    private val connections = Nearby.getConnectionsClient(context)

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) =
            listener.onConnectionInitiated(endpointId, info.endpointName, info.authenticationDigits)

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val code = result.status.statusCode
            val outcome = when (code) {
                ConnectionsStatusCodes.STATUS_OK -> ConnectionOutcome.Accepted
                ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> ConnectionOutcome.Rejected
                else -> ConnectionOutcome.Failed(describeStatus(code))
            }
            listener.onConnectionResult(endpointId, outcome)
        }

        override fun onDisconnected(endpointId: String) = listener.onDisconnected(endpointId)
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) =
            listener.onEndpointFound(endpointId, info.endpointName)

        override fun onEndpointLost(endpointId: String) = listener.onEndpointLost(endpointId)
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> payload.asBytes()?.let { listener.onBytesReceived(endpointId, it) }
                Payload.Type.FILE -> listener.onFileReceived(endpointId, payload.id, GmsIncomingFile(payload))
                else -> Log.w(TAG, "Ignoring unsupported payload type ${payload.type}")
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val status = when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> TransferStatus.SUCCESS
                PayloadTransferUpdate.Status.FAILURE -> TransferStatus.FAILURE
                PayloadTransferUpdate.Status.CANCELED -> TransferStatus.CANCELED
                else -> TransferStatus.IN_PROGRESS
            }
            listener.onTransferUpdate(endpointId, update.payloadId, status, update.totalBytes)
        }
    }

    override fun startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        val options = AdvertisingOptions.Builder().setStrategy(strategy.toGms()).build()
        connections.startAdvertising(name, serviceId, lifecycleCallback, options).reportFailure(onFailure)
    }

    override fun stopAdvertising() = connections.stopAdvertising()

    override fun startDiscovery(serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit) {
        val options = DiscoveryOptions.Builder().setStrategy(strategy.toGms()).build()
        connections.startDiscovery(serviceId, discoveryCallback, options).reportFailure(onFailure)
    }

    override fun stopDiscovery() = connections.stopDiscovery()

    override fun requestConnection(name: String, endpointId: String, onFailure: (String) -> Unit) =
        connections.requestConnection(name, endpointId, lifecycleCallback).reportFailure(onFailure)

    override fun acceptConnection(endpointId: String, onFailure: (String) -> Unit) =
        connections.acceptConnection(endpointId, payloadCallback).reportFailure(onFailure)

    override fun rejectConnection(endpointId: String, onFailure: (String) -> Unit) =
        connections.rejectConnection(endpointId).reportFailure(onFailure)

    override fun sendBytes(endpointIds: List<String>, bytes: ByteArray, onFailure: (String) -> Unit) =
        connections.sendPayload(endpointIds, Payload.fromBytes(bytes)).reportFailure(onFailure)

    override fun openFile(uri: String): OutgoingFile? {
        val descriptor = openForRead(uri) ?: return null
        // Payload.fromFile takes ownership of the descriptor.
        return GmsOutgoingFile(Payload.fromFile(descriptor))
    }

    override fun sendFile(endpointIds: List<String>, file: OutgoingFile, onFailure: (String) -> Unit) =
        connections.sendPayload(endpointIds, (file as GmsOutgoingFile).payload).reportFailure(onFailure)

    override fun cancelPayload(payloadId: Long) {
        connections.cancelPayload(payloadId)
    }

    override fun stopAllEndpoints() = connections.stopAllEndpoints()

    /**
     * Opens a photo for sending: a `content://` URI from the photo picker, a `file://` URI, or a
     * bare path (received photos, which the host relays). Returns null rather than throwing when
     * the photo cannot be read, for example deleted from the gallery since it was imported.
     */
    internal fun openForRead(uri: String): ParcelFileDescriptor? {
        val parsed = Uri.parse(uri)
        return runCatching {
            when (parsed.scheme) {
                "file", null -> parsed.path?.let { ParcelFileDescriptor.open(File(it), ParcelFileDescriptor.MODE_READ_ONLY) }
                else -> context.contentResolver.openFileDescriptor(parsed, "r")
            }
        }.onFailure { Log.w(TAG, "Cannot open a photo for reading", it) }.getOrNull()
    }

    private inner class GmsIncomingFile(private val payload: Payload) : StreamIncomingFile {
        /** Each accessor is null on some device and API combination, so all three are tried. */
        @Suppress("DEPRECATION") // asJavaFile is the only way on payloads from before Android 11.
        override fun openStream(): InputStream? {
            val file = payload.asFile() ?: return null
            runCatching { file.asParcelFileDescriptor() }.getOrNull()
                ?.let { return ParcelFileDescriptor.AutoCloseInputStream(it) }
            file.asJavaFile()?.let { return it.inputStream() }
            file.asUri()?.let { return context.contentResolver.openInputStream(it) }
            return null
        }

        override fun close() = payload.close()
    }

    private class GmsOutgoingFile(val payload: Payload) : OutgoingFile {
        override val payloadId: Long get() = payload.id
        override fun close() = payload.close()
    }

    private fun NearbyStrategy.toGms(): Strategy = when (this) {
        NearbyStrategy.P2P_CLUSTER -> Strategy.P2P_CLUSTER
        NearbyStrategy.P2P_STAR -> Strategy.P2P_STAR
    }

    /** Nearby reports permission and radio problems only here: without it they look like "nothing happens". */
    private fun Task<*>.reportFailure(onFailure: (String) -> Unit) {
        addOnFailureListener { e ->
            val detail = if (e is ApiException) describeStatus(e.statusCode) else e.message ?: e.javaClass.simpleName
            Log.w(TAG, "Nearby call failed: $detail")
            onFailure(detail)
        }
    }

    private fun describeStatus(code: Int) = "${ConnectionsStatusCodes.getStatusCodeString(code)} ($code)"
}
