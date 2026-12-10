package com.randompic.media

/**
 * Where a [StoredAnalysisCache] keeps its text: a file in the app's private storage, left out of
 * backups (Android: #37). Its content never leaves the device.
 */
interface AnalysisStore {
    /** The text last written, or null when there is none. */
    fun read(): String?

    fun write(text: String)

    fun delete()
}

/**
 * An [AnalysisCache] kept on the device between launches (decision D1, issue #37), so that an
 * import only analyzes the photos added or modified since the last one.
 *
 * It reads [store] once, on first use, works in memory, and writes the whole cache back on [save]. The text
 * starts with a header and the classifier's [version]: text written by another version, or text
 * it cannot read, counts as an empty cache. It is not thread-safe: use it from one thread.
 */
class StoredAnalysisCache(
    private val store: AnalysisStore,
    private val version: String
) : AnalysisCache {

    private class Entry(val modifiedAtMs: Long, val analysis: PhotoAnalysis)

    /** Read on first use, not when the app builds the cache at launch. */
    private val entries: MutableMap<String, Entry> by lazy { load() }
    private var changed = false

    val size: Int get() = entries.size

    override fun get(photo: PhotoInfo): PhotoAnalysis? =
        entries[photo.id]?.takeIf { it.modifiedAtMs == photo.modifiedAtMs }?.analysis

    override fun put(photo: PhotoInfo, analysis: PhotoAnalysis) {
        if (!analysis.reliable || !photo.id.isStorable()) return
        entries[photo.id] = Entry(photo.modifiedAtMs, analysis)
        changed = true
    }

    override fun clear() {
        entries.clear()
        changed = false
        store.delete()
    }

    override fun retainOnly(photoIds: Set<String>) {
        if (entries.keys.retainAll(photoIds)) changed = true
    }

    override fun save() {
        if (!changed) return
        store.write(encode())
        changed = false
    }

    private fun encode(): String = buildString {
        append(HEADER).append('\n')
        append(VERSION_PREFIX).append(version.replace('\n', ' ')).append('\n')
        for ((id, entry) in entries) {
            val categories = entry.analysis.categories.map { it.name }.filter { it.isStorable() && ',' !in it }
            append(id).append('\t').append(entry.modifiedAtMs).append('\t')
            append(categories.sorted().joinToString(",")).append('\n')
        }
    }

    private fun load(): MutableMap<String, Entry> {
        val lines = store.read()?.lines() ?: return mutableMapOf()
        val storedVersion = version.replace('\n', ' ')
        if (lines.getOrNull(0) != HEADER || lines.getOrNull(1) != VERSION_PREFIX + storedVersion) {
            return mutableMapOf()
        }
        val loaded = mutableMapOf<String, Entry>()
        for (line in lines.drop(2)) {
            val fields = line.split('\t')
            if (fields.size != 3 || fields[0].isEmpty()) continue
            val modifiedAt = fields[1].toLongOrNull() ?: continue
            val categories = fields[2].split(',').filter { it.isNotEmpty() }.map(::PhotoCategory).toSet()
            loaded[fields[0]] = Entry(modifiedAt, PhotoAnalysis(categories))
        }
        return loaded
    }

    private fun String.isStorable() = isNotEmpty() && '\t' !in this && '\n' !in this && '\r' !in this

    private companion object {
        const val HEADER = "randompic-analysis 1"
        const val VERSION_PREFIX = "classifier "
    }
}
