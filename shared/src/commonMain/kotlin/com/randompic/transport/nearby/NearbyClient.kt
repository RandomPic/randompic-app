package com.randompic.transport.nearby

/**
 * The slice of Nearby Connections that [NearbySessionTransport] uses, in plain Kotlin types.
 *
 * Nearby's classes (Play services' `ConnectionsClient` and `Payload` on Android, the
 * `ConnectionManager` of the Swift SDK on iOS) cannot be built in a unit test, and the radio
 * cannot be used on an emulator or a simulator. Behind this interface the whole transport logic
 * is shared by both apps and runs in tests against a simulated radio; only each app's adapter, a
 * thin one-to-one translation, needs a device (`GmsNearbyClient` on Android).
 *
 * Every call returns at once. A call Nearby refuses reports through its `onFailure`, with a
 * detail that names the Nearby status code (for example `MISSING_PERMISSION_BLUETOOTH (8032)`).
 * Outcomes arrive through the [NearbyListener] given when the client was created.
 */
interface NearbyClient {
    fun startAdvertising(name: String, serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit)
    fun stopAdvertising()

    fun startDiscovery(serviceId: String, strategy: NearbyStrategy, onFailure: (String) -> Unit)
    fun stopDiscovery()

    fun requestConnection(name: String, endpointId: String, onFailure: (String) -> Unit)
    fun acceptConnection(endpointId: String, onFailure: (String) -> Unit)
    fun rejectConnection(endpointId: String, onFailure: (String) -> Unit)

    fun sendBytes(endpointIds: List<String>, bytes: ByteArray, onFailure: (String) -> Unit)

    /** Opens the local photo at [uri] for sending, or returns null when it cannot be read. */
    fun openFile(uri: String): OutgoingFile?
    fun sendFile(endpointIds: List<String>, file: OutgoingFile, onFailure: (String) -> Unit)

    /** Stops a transfer, incoming or outgoing. Both sides then get [TransferStatus.CANCELED]. */
    fun cancelPayload(payloadId: Long)

    /** Drops every connection and handshake, and stops advertising and discovery. */
    fun stopAllEndpoints()
}

/** Nearby's topology. Advertiser and discoverer must use the same one. */
enum class NearbyStrategy { P2P_CLUSTER, P2P_STAR }

/** How a requested connection ended, once both sides answered. */
sealed interface ConnectionOutcome {
    data object Accepted : ConnectionOutcome
    data object Rejected : ConnectionOutcome
    data class Failed(val detail: String) : ConnectionOutcome
}

enum class TransferStatus { IN_PROGRESS, SUCCESS, FAILURE, CANCELED }

/**
 * A photo being received. Its bytes are only complete once its transfer reports
 * [TransferStatus.SUCCESS]; the app's [ReceivedMediaFiles] then copies them, since it is the one
 * that knows how its own client gives them.
 */
interface IncomingFile {
    fun close()
}

/** A local photo opened for sending. Its [payloadId] exists before sending, so a header can announce it. */
interface OutgoingFile {
    val payloadId: Long
    fun close()
}

/** Nearby's callbacks. Nearby calls them on its own thread (the main thread on Android). */
interface NearbyListener {
    fun onEndpointFound(endpointId: String, endpointName: String)
    fun onEndpointLost(endpointId: String)

    /** Both sides get it, with the same digits, for a request made by either side. */
    fun onConnectionInitiated(endpointId: String, endpointName: String, authenticationDigits: String)
    fun onConnectionResult(endpointId: String, outcome: ConnectionOutcome)
    fun onDisconnected(endpointId: String)

    fun onBytesReceived(endpointId: String, bytes: ByteArray)

    /** A file starts arriving. Its progress, on both sides, arrives through [onTransferUpdate]. */
    fun onFileReceived(endpointId: String, payloadId: Long, file: IncomingFile)
    fun onTransferUpdate(endpointId: String, payloadId: Long, status: TransferStatus, totalBytes: Long)
}
