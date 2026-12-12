package com.randompic.android.transport

import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.randompic.transport.tcp.ByteLink
import com.randompic.transport.tcp.LanPlatform
import com.randompic.transport.tcp.LanServiceListener
import com.randompic.transport.tcp.SocketByteLink
import com.randompic.transport.tcp.WritableIncomingFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The local network of the TCP transport on Android (issue #44, option c of decision D2): a
 * server socket published with NSD (mDNS), NSD discovery, and sockets. The transport logic and
 * the encryption are the shared `TcpNearbyClient`, as on iOS (`LanNetwork.swift`).
 *
 * Service ids are `nsd:<name>` for a phone found by browsing, or `tcp:<host>:<port>` for a fixed
 * address (tests). Connecting resolves the name with NSD first: an address obtained this way
 * stays reachable when Android 17's local network protection applies (targetSdk 37).
 */
class AndroidLanPlatform(context: Context, private val stagingDirectory: File) : LanPlatform {

    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(NsdManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** NsdManager resolves one service at a time before Android 14 (FAILURE_ALREADY_ACTIVE). */
    private val resolving = Mutex()

    @Volatile private var server: ServerSocket? = null

    /** The port the server listens on, once started. */
    val boundPort: Int? get() = server?.localPort
    @Volatile private var registration: NsdManager.RegistrationListener? = null
    @Volatile private var ownServiceName: String? = null
    @Volatile private var discovery: NsdManager.DiscoveryListener? = null

    override suspend fun startServer(onLink: (ByteLink) -> Unit): Int = withContext(Dispatchers.IO) {
        val socket = ServerSocket(0)
        server = socket
        scope.launch {
            while (isActive) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                onLink(SocketByteLink(client))
            }
        }
        socket.localPort
    }

    override fun stopServer() {
        server?.close()
        server = null
    }

    override fun advertise(name: String, port: Int, onFailure: (String) -> Unit) {
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            // NSD renames the service on a name conflict: keep the name it chose, to skip it.
            override fun onServiceRegistered(info: NsdServiceInfo) {
                ownServiceName = info.serviceName
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) =
                onFailure("NSD registration failed: $errorCode")

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        stopAdvertising()
        registration = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    override fun stopAdvertising() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
        ownServiceName = null
    }

    override fun browse(listener: LanServiceListener, onFailure: (String) -> Unit) {
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                val name = info.serviceName
                if (name != ownServiceName) listener.onServiceFound(NSD_PREFIX + name, name)
            }

            override fun onServiceLost(info: NsdServiceInfo) = listener.onServiceLost(NSD_PREFIX + info.serviceName)

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) =
                onFailure("NSD discovery failed: $errorCode")

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        stopBrowsing()
        discovery = discoveryListener
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
    }

    override fun stopBrowsing() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
    }

    override suspend fun connect(serviceId: String): ByteLink = withContext(Dispatchers.IO) {
        val address = when {
            serviceId.startsWith(NSD_PREFIX) -> resolve(serviceId.removePrefix(NSD_PREFIX))
            serviceId.startsWith(TCP_PREFIX) -> {
                val hostAndPort = serviceId.removePrefix(TCP_PREFIX)
                InetSocketAddress(hostAndPort.substringBeforeLast(':'), hostAndPort.substringAfterLast(':').toInt())
            }
            else -> throw IllegalArgumentException("unknown service id: $serviceId")
        }
        val socket = Socket()
        try {
            socket.connect(address, CONNECT_TIMEOUT_MS)
        } catch (e: Exception) {
            socket.close()
            throw e
        }
        SocketByteLink(socket)
    }

    @Suppress("DEPRECATION") // resolveService: its successor, registerServiceInfoCallback, is API 34+.
    private suspend fun resolve(name: String): InetSocketAddress = resolving.withLock {
        withTimeout(CONNECT_TIMEOUT_MS.toLong()) {
            suspendCancellableCoroutine { continuation ->
                val info = NsdServiceInfo().apply {
                    serviceName = name
                    serviceType = SERVICE_TYPE
                }
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = if (Build.VERSION.SDK_INT >= 34) resolved.hostAddresses.firstOrNull() else resolved.host
                        if (host == null) {
                            continuation.resumeWithException(IllegalStateException("$name has no address"))
                        } else {
                            continuation.resume(InetSocketAddress(host, resolved.port))
                        }
                    }

                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) =
                        continuation.resumeWithException(IllegalStateException("cannot resolve $name: $errorCode"))
                })
            }
        }
    }

    override fun readPhoto(uri: String): ByteArray? = runCatching {
        appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
    }.getOrNull()

    override fun newIncomingFile(): WritableIncomingFile {
        stagingDirectory.mkdirs()
        return StagedFile(File.createTempFile("incoming-", ".bin", stagingDirectory))
    }

    /** Stops everything and closes the server. The platform cannot be used again. */
    fun close() {
        stopBrowsing()
        stopAdvertising()
        stopServer()
        scope.cancel()
    }

    /** A photo written to [file] as it arrives, then read by [DirectoryMediaFiles]. */
    private class StagedFile(private val file: File) : WritableIncomingFile, StreamIncomingFile {
        override fun append(bytes: ByteArray) = file.appendBytes(bytes)
        override fun openStream(): InputStream? = runCatching { file.inputStream() }.getOrNull()
        override fun close() {
            file.delete()
        }
    }

    companion object {
        /** The same type as iOS (`LanNetwork.serviceType`). */
        const val SERVICE_TYPE = "_randompic._tcp"
        const val NSD_PREFIX = "nsd:"
        const val TCP_PREFIX = "tcp:"
        const val CONNECT_TIMEOUT_MS = 10_000
    }
}
