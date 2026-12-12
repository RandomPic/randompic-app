package com.randompic.transport.nearby

/**
 * [ReceivedMediaFiles] in memory, for tests on every platform. URIs are `memory://<directory>/<name>`.
 * It refuses any name that is not a plain file name, as a real directory must.
 */
class InMemoryMediaFiles(private val directory: String = "received") : ReceivedMediaFiles {

    private val lock = newReentrantLock()
    private val stored = LinkedHashMap<String, ByteArray>()

    /** Decides [isImage] from the stored bytes. */
    var imageCheck: (ByteArray) -> Boolean = { true }

    /** Runs at the start of each copy, with the destination name: a test can act during a copy. */
    var onCopy: (String) -> Unit = {}

    /** When true, [rename] fails, as a platform may. */
    var refuseRenames = false

    override fun copy(file: IncomingFile, name: String): String? {
        requirePlain(name)
        onCopy(name)
        val incoming = file as FakeIncomingFile
        val bytes = incoming.bytes ?: return "payload had no readable source"
        val cutAfter = incoming.cutAfter
        if (cutAfter != null) {
            // What a real copy leaves behind when the link drops midway: a partial file.
            lock.withLock { stored[name] = bytes.copyOf(cutAfter) }
            throw IllegalStateException("link dropped")
        }
        lock.withLock { stored[name] = bytes.copyOf() }
        return null
    }

    override fun isImage(name: String): Boolean = imageCheck(lock.withLock { stored.getValue(name) })

    override fun rename(from: String, to: String): Boolean = lock.withLock {
        requirePlain(to)
        if (refuseRenames) return@withLock false
        val bytes = stored.remove(from) ?: return@withLock false
        stored[to] = bytes
        true
    }

    override fun delete(name: String) {
        lock.withLock { stored.remove(name) }
    }

    override fun names(): List<String> = lock.withLock { stored.keys.toList() }

    override fun uriOf(name: String): String = "memory://$directory/$name"

    /** The bytes stored at [uri] in this directory, or null. */
    fun bytesAt(uri: String): ByteArray? = lock.withLock { stored.entries.firstOrNull { uriOf(it.key) == uri }?.value }

    private fun requirePlain(name: String) =
        require('/' !in name && name != "." && name != "..") { "not a plain file name: $name" }
}
