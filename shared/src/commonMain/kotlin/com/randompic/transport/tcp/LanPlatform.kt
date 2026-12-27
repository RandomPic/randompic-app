package com.randompic.transport.tcp

import com.randompic.transport.nearby.IncomingFile

/**
 * What [TcpNearbyClient] needs from each platform: a TCP server, outgoing connections and mDNS
 * (NSD on Android, Bonjour on iOS). Every call returns at once or suspends; none blocks a thread.
 */
interface LanPlatform {
    /** Starts accepting connections and returns the port. Each new connection goes to [onLink]. */
    suspend fun startServer(onLink: (ByteLink) -> Unit): Int
    fun stopServer()

    /** Publishes this phone as [name] on [port], under the game's service type. */
    fun advertise(name: String, port: Int, onFailure: (String) -> Unit)
    fun stopAdvertising()

    fun browse(listener: LanServiceListener, onFailure: (String) -> Unit)
    fun stopBrowsing()

    /** Opens a connection to a service that [browse] found, even after [stopBrowsing]. */
    suspend fun connect(serviceId: String): ByteLink

    /** The bytes of the local photo at [uri], or null when it cannot be read. */
    fun readPhoto(uri: String): ByteArray?

    /** Somewhere to write a photo as it arrives, in the form this platform's media files read. */
    fun newIncomingFile(): WritableIncomingFile
}

/** Services of the game's type on the local network. Called on any thread. */
interface LanServiceListener {
    fun onServiceFound(serviceId: String, name: String)
    fun onServiceLost(serviceId: String)
}

/** An [IncomingFile] that [TcpNearbyClient] fills chunk by chunk. */
interface WritableIncomingFile : IncomingFile {
    fun append(bytes: ByteArray)
}
