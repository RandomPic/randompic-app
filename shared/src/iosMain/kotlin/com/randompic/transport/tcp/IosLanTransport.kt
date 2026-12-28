package com.randompic.transport.tcp

import com.randompic.diagnostics.DiagnosticLog
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.nearby.FileManagerMediaFiles
import com.randompic.transport.nearby.LocalIncomingFile
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/**
 * The network of the iOS app's TCP transport (issue #44), written in Swift on Network.framework:
 * Bonjour publication and browsing, a TCP listener and connections. Callbacks may come on any
 * queue. Swift cannot implement Kotlin's suspending functions, hence these callbacks.
 */
interface SwiftLanNetwork {
    /** Calls [onReady] once with the port, or with null and a reason. */
    fun startServer(onConnection: (SwiftConnection) -> Unit, onReady: (Int?, String?) -> Unit)
    fun stopServer()
    fun advertise(name: String, port: Int, onFailure: (String) -> Unit)
    fun stopAdvertising()
    fun browse(listener: LanServiceListener, onFailure: (String) -> Unit)
    fun stopBrowsing()

    /** Connects to a service that [browse] found, even after [stopBrowsing], or to `tcp:<host>:<port>`. */
    fun connect(serviceId: String, onReady: (SwiftConnection?, String?) -> Unit)
}

/** One TCP connection of Network.framework. */
interface SwiftConnection {
    /** Calls [onData] once: bytes, or null at the end of the stream, or an error. */
    fun receive(maxLength: Int, onData: (NSData?, String?) -> Unit)
    fun send(data: NSData, onSent: (String?) -> Unit)
    fun cancel()
}

/** The CryptoKit side of [SessionCrypto], with `Data` for bytes. */
interface SwiftCrypto {
    /** Not `newKeyPair`: Objective-C reserves the `new` prefix, and Swift would see `doNewKeyPair`. */
    fun generateKeyPair(): SwiftKeyPair
    fun sha256(data: NSData): NSData
    fun hkdf(secret: NSData, salt: NSData, info: NSData, length: Int): NSData
    fun seal(key: NSData, nonce: NSData, plaintext: NSData): NSData

    /** The plaintext, or null when [sealed] does not open with this key and nonce. */
    fun unseal(key: NSData, nonce: NSData, sealed: NSData): NSData?
}

interface SwiftKeyPair {
    val publicKey: NSData
    fun agree(peerPublicKey: NSData): NSData?
}

/**
 * The iOS app's TCP transport: the shared logic over [TcpNearbyClient], with [network] and
 * [crypto] from Swift. Received photos go to [receivedMediaDirectory].
 */
fun iosTcpSessionTransport(
    network: SwiftLanNetwork,
    crypto: SwiftCrypto,
    receivedMediaDirectory: String,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    log: (String) -> Unit = {}
): SessionTransport = iosTcpSessionTransport(network, crypto, receivedMediaDirectory, diagnostics, log, TCP_HANDSHAKE_TIMEOUT_MS)

/**
 * The same transport, whose handshakes may take [handshakeTimeoutMs], and which then waits for a
 * silent peer: for the cross-platform tests on a loaded CI runner only (see [TcpNearbyClient]).
 */
@OptIn(ExperimentalForeignApi::class)
fun iosTcpSessionTransport(
    network: SwiftLanNetwork,
    crypto: SwiftCrypto,
    receivedMediaDirectory: String,
    diagnostics: DiagnosticLog,
    log: (String) -> Unit,
    handshakeTimeoutMs: Long
): SessionTransport {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val staging = "$receivedMediaDirectory-incoming"
    // A killed app can leave a partial photo there (audit S6, issue #172), as on Android.
    NSFileManager.defaultManager.removeItemAtPath(staging, error = null)
    val platform = IosLanPlatform(network, staging)
    val pingEveryMs = TCP_PING_EVERY_MS.takeIf { handshakeTimeoutMs == TCP_HANDSHAKE_TIMEOUT_MS }
    return NearbySessionTransport(
        newClient = { listener -> TcpNearbyClient(platform, IosSessionCrypto(crypto), listener, scope, handshakeTimeoutMs, pingEveryMs) },
        assembler = MediaPayloadAssembler(FileManagerMediaFiles(receivedMediaDirectory)),
        scope = scope,
        diagnostics = diagnostics,
        log = log
    )
}

/** Something Swift can stop. */
fun interface Stoppable {
    fun stop()
}

/** Calls [onEvent] for each event of this transport, on a background thread, until stopped. */
fun SessionTransport.watch(onEvent: (TransportEvent) -> Unit): Stoppable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    scope.launch { events.collect { onEvent(it) } }
    return Stoppable { scope.cancel() }
}

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val bytes = ByteArray(size)
    if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}

private class IosSessionCrypto(private val swift: SwiftCrypto) : SessionCrypto {
    private class Pair(val swift: SwiftKeyPair) : EphemeralKeyPair {
        override val publicKey: ByteArray = swift.publicKey.toByteArray()
    }

    override fun newKeyPair(): EphemeralKeyPair = Pair(swift.generateKeyPair())
    override fun agree(own: EphemeralKeyPair, peerPublicKey: ByteArray) =
        (own as Pair).swift.agree(peerPublicKey.toNSData())?.toByteArray()
    override fun sha256(data: ByteArray) = swift.sha256(data.toNSData()).toByteArray()
    override fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int) =
        swift.hkdf(secret.toNSData(), salt.toNSData(), info.toNSData(), length).toByteArray()
    override fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray) =
        swift.seal(key.toNSData(), nonce.toNSData(), plaintext.toNSData()).toByteArray()
    override fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray) =
        swift.unseal(key.toNSData(), nonce.toNSData(), sealed.toNSData())?.toByteArray()
}

@OptIn(ExperimentalForeignApi::class)
private class IosLanPlatform(private val network: SwiftLanNetwork, private val stagingDirectory: String) : LanPlatform {

    override suspend fun startServer(onLink: (ByteLink) -> Unit): Int = suspendCancellableCoroutine { continuation ->
        network.startServer(
            onConnection = { onLink(ConnectionLink(it)) },
            onReady = { port, error ->
                if (port != null) continuation.resume(port) else continuation.resumeWithException(IllegalStateException(error))
            }
        )
    }

    override fun stopServer() = network.stopServer()
    override fun advertise(name: String, port: Int, onFailure: (String) -> Unit) = network.advertise(name, port, onFailure)
    override fun stopAdvertising() = network.stopAdvertising()
    override fun browse(listener: LanServiceListener, onFailure: (String) -> Unit) = network.browse(listener, onFailure)
    override fun stopBrowsing() = network.stopBrowsing()

    override suspend fun connect(serviceId: String): ByteLink = suspendCancellableCoroutine { continuation ->
        network.connect(serviceId) { connection, error ->
            if (connection != null) continuation.resume(ConnectionLink(connection))
            else continuation.resumeWithException(IllegalStateException(error))
        }
    }

    override fun readPhoto(uri: String): ByteArray? {
        if (!uri.startsWith("file:")) return null
        val path = NSURL.URLWithString(uri)?.path ?: return null
        return NSData.create(contentsOfFile = path)?.toByteArray()
    }

    override fun newIncomingFile(): WritableIncomingFile {
        NSFileManager.defaultManager.createDirectoryAtPath(
            stagingDirectory, withIntermediateDirectories = true, attributes = null, error = null
        )
        return StagedFile("$stagingDirectory/incoming-${Random.nextLong() and Long.MAX_VALUE}.bin")
    }

    /** A photo written to [path] as it arrives, then copied by [FileManagerMediaFiles]. */
    private class StagedFile(override val path: String) : WritableIncomingFile, LocalIncomingFile {
        override fun append(bytes: ByteArray) {
            val file = fopen(path, "ab") ?: error("cannot write $path")
            try {
                if (bytes.isNotEmpty()) {
                    val written = bytes.usePinned { fwrite(it.addressOf(0), 1u, bytes.size.toULong(), file) }
                    check(written == bytes.size.toULong()) { "short write to $path" }
                }
            } finally {
                fclose(file)
            }
        }

        override fun close() {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    private class ConnectionLink(private val connection: SwiftConnection) : ByteLink {
        private var pending = ByteArray(0)

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pending.isEmpty()) {
                pending = suspendCancellableCoroutine { continuation ->
                    connection.receive(maxOf(length, 64 * 1024)) { data, error ->
                        when {
                            error != null -> continuation.resumeWithException(IllegalStateException(error))
                            else -> continuation.resume(data?.toByteArray() ?: ByteArray(0))
                        }
                    }
                }
                if (pending.isEmpty()) return -1
            }
            val count = minOf(length, pending.size)
            pending.copyInto(buffer, offset, 0, count)
            pending = pending.copyOfRange(count, pending.size)
            return count
        }

        override suspend fun write(bytes: ByteArray) = suspendCancellableCoroutine { continuation ->
            connection.send(bytes.toNSData()) { error ->
                if (error == null) continuation.resume(Unit) else continuation.resumeWithException(IllegalStateException(error))
            }
        }

        override fun close() = connection.cancel()
    }
}
