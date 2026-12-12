package com.randompic.transport.tcp

import com.randompic.transport.nearby.IncomingFile
import com.randompic.transport.nearby.ReceivedMediaFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI

/**
 * [LanPlatform] on plain Java sockets, without mDNS: the JVM peer of the cross-platform test
 * (issue #44) listens on a fixed port of [address], and connects to `tcp:<host>:<port>` ids.
 */
class JvmLanPlatform(
    private val address: InetAddress,
    private val port: Int,
    private val stagingDirectory: File
) : LanPlatform {

    private var server: ServerSocket? = null

    /** The port the server listens on, once started: [port] or, for 0, the one the system chose. */
    val boundPort: Int? get() = server?.localPort
    private var accepting: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO)

    override suspend fun startServer(onLink: (ByteLink) -> Unit): Int = withContext(Dispatchers.IO) {
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(address, port))
        server = socket
        accepting = scope.launch {
            while (isActive) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                onLink(SocketLink(client))
            }
        }
        socket.localPort
    }

    override fun stopServer() {
        accepting?.cancel()
        server?.close()
        server = null
    }

    override fun advertise(name: String, port: Int, onFailure: (String) -> Unit) = Unit
    override fun stopAdvertising() = Unit
    override fun browse(listener: LanServiceListener, onFailure: (String) -> Unit) = onFailure("no mDNS on the JVM peer")
    override fun stopBrowsing() = Unit

    override suspend fun connect(serviceId: String): ByteLink = withContext(Dispatchers.IO) {
        require(serviceId.startsWith("tcp:")) { "the JVM peer only connects to tcp:<host>:<port>" }
        val host = serviceId.removePrefix("tcp:").substringBeforeLast(':')
        val port = serviceId.substringAfterLast(':').toInt()
        SocketLink(Socket(host, port))
    }

    override fun readPhoto(uri: String): ByteArray? =
        runCatching { File(URI(uri)).readBytes() }.getOrNull()

    override fun newIncomingFile(): WritableIncomingFile {
        stagingDirectory.mkdirs()
        return StagedFile(File.createTempFile("incoming-", ".bin", stagingDirectory))
    }

    fun close() {
        stopServer()
        scope.cancel()
    }

    /** A photo written to [file] as it arrives. */
    class StagedFile(val file: File) : WritableIncomingFile {
        override fun append(bytes: ByteArray) = file.appendBytes(bytes)
        override fun close() {
            file.delete()
        }
    }

    private class SocketLink(private val socket: Socket) : ByteLink {
        init {
            // Small frames (accept, hello, votes) leave at once instead of waiting for more bytes.
            socket.tcpNoDelay = true
        }

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            withContext(Dispatchers.IO) { socket.getInputStream().read(buffer, offset, length) }

        override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
            socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
        }

        override fun close() = socket.close()
    }
}

/** [ReceivedMediaFiles] in a directory, for [JvmLanPlatform.StagedFile]s. Every file counts as an image. */
class JvmDirectoryMediaFiles(private val directory: File) : ReceivedMediaFiles {
    init {
        directory.mkdirs()
    }

    override fun copy(file: IncomingFile, name: String): String? {
        val source = (file as? JvmLanPlatform.StagedFile)?.file ?: return "payload had no readable source"
        source.copyTo(fileOf(name), overwrite = true)
        return null
    }

    override fun isImage(name: String) = true
    override fun rename(from: String, to: String) = fileOf(from).renameTo(fileOf(to))
    override fun delete(name: String) {
        fileOf(name).delete()
    }

    override fun names(): List<String> = directory.list()?.toList().orEmpty()
    override fun uriOf(name: String): String = fileOf(name).toURI().toString()

    private fun fileOf(name: String): File {
        require('/' !in name && name != "." && name != "..") { "not a plain file name: $name" }
        return File(directory, name)
    }
}
