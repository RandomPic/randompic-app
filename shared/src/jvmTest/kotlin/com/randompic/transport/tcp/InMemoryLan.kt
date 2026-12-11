package com.randompic.transport.tcp

import com.randompic.transport.nearby.IncomingFile
import com.randompic.transport.nearby.ReceivedMediaFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * A local network in memory: each phone's [LanPlatform] publishes, browses and connects through
 * it, over [InMemoryByteLink] pairs. Everything runs on the test's scope.
 */
class InMemoryLan(private val scope: CoroutineScope) {

    private class Advert(val phone: String, val name: String)
    private class Wire(val a: String, val b: String, val aEnd: InMemoryByteLink, val bEnd: InMemoryByteLink)

    private val servers = HashMap<String, (ByteLink) -> Unit>()
    private val adverts = LinkedHashMap<String, Advert>()
    private val browsers = HashMap<String, LanServiceListener>()
    private val wires = mutableListOf<Wire>()
    private val held = mutableSetOf<Pair<String, String>>()

    /** From the next large write (a photo chunk) on, bytes from [from] to [to] wait until the link closes. */
    fun holdNextTransfer(from: String, to: String) {
        held += from to to
    }

    /** Both ends of every link between [a] and [b] read the end of the stream. */
    fun loseLink(a: String, b: String) {
        wires.filter { setOf(it.a, it.b) == setOf(a, b) }.forEach { it.aEnd.close(); it.bEnd.close() }
    }

    fun platform(phone: String): Phone = Phone(phone)

    inner class Phone(private val phone: String) : LanPlatform {
        val photos = HashMap<String, ByteArray>()

        override suspend fun startServer(onLink: (ByteLink) -> Unit): Int {
            servers[phone] = onLink
            return 1
        }

        override fun stopServer() {
            servers.remove(phone)
        }

        override fun advertise(name: String, port: Int, onFailure: (String) -> Unit) {
            val id = "service-$phone"
            adverts[id] = Advert(phone, name)
            browsers.filterKeys { it != phone }.values.forEach { it.onServiceFound(id, name) }
        }

        override fun stopAdvertising() {
            val id = "service-$phone"
            if (adverts.remove(id) != null) browsers.filterKeys { it != phone }.values.forEach { it.onServiceLost(id) }
        }

        override fun browse(listener: LanServiceListener, onFailure: (String) -> Unit) {
            browsers[phone] = listener
            adverts.filterValues { it.phone != phone }.forEach { (id, advert) -> listener.onServiceFound(id, advert.name) }
        }

        override fun stopBrowsing() {
            browsers.remove(phone)
        }

        override suspend fun connect(serviceId: String): ByteLink {
            val target = adverts[serviceId]?.phone ?: error("no such service: $serviceId")
            val accept = servers[target] ?: error("$target is not listening")
            val (here, there) = InMemoryByteLink.pair()
            val outgoing = HeldLink(here, phone, target)
            val incoming = HeldLink(there, target, phone)
            wires += Wire(phone, target, here, there)
            scope.launch { accept(incoming) }
            return outgoing
        }

        override fun readPhoto(uri: String): ByteArray? = photos[uri]?.copyOf()

        override fun newIncomingFile(): WritableIncomingFile = BufferFile()
    }

    /** Applies [holdNextTransfer] to what [from] writes to [to]. */
    private inner class HeldLink(private val link: InMemoryByteLink, private val from: String, private val to: String) : ByteLink by link {
        private var holding = false

        override suspend fun write(bytes: ByteArray) {
            if (!holding && bytes.size > 1_000 && held.remove(from to to)) holding = true
            if (!holding) link.write(bytes)
        }
    }
}

/** A photo received in memory. */
class BufferFile : WritableIncomingFile {
    var bytes = ByteArray(0)
        private set

    override fun append(bytes: ByteArray) {
        this.bytes += bytes
    }

    override fun close() = Unit
}

/** [ReceivedMediaFiles] in memory for [BufferFile]s, with URIs `memory://<directory>/<name>`. */
class BufferMediaFiles(private val directory: String) : ReceivedMediaFiles {
    private val stored = LinkedHashMap<String, ByteArray>()

    override fun copy(file: IncomingFile, name: String): String? {
        stored[name] = (file as BufferFile).bytes.copyOf()
        return null
    }

    override fun isImage(name: String) = true

    override fun rename(from: String, to: String): Boolean {
        stored[to] = stored.remove(from) ?: return false
        return true
    }

    override fun delete(name: String) {
        stored.remove(name)
    }

    override fun names(): List<String> = stored.keys.toList()

    override fun uriOf(name: String) = "memory://$directory/$name"

    fun bytesAt(uri: String): ByteArray? = stored.entries.firstOrNull { uriOf(it.key) == uri }?.value
}
