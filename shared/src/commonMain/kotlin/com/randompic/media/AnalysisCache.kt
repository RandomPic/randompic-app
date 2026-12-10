package com.randompic.media

/**
 * Remembers each photo's [PhotoAnalysis] on the device (decision D1), so that a later import only
 * classifies the photos added or modified since. An entry is valid for the [PhotoInfo.modifiedAtMs]
 * it was made at: a modified photo is analyzed again.
 *
 * The apps keep it on disk (Android: #37); its content never leaves the device.
 */
interface AnalysisCache {
    /** The analysis of [photo], or null when there is none for its current version. */
    fun get(photo: PhotoInfo): PhotoAnalysis?

    fun put(photo: PhotoInfo, analysis: PhotoAnalysis)

    /** Forgets everything, as the player can ask in the settings. */
    fun clear()
}

/** An [AnalysisCache] in memory, for tests and as the base of the platforms' stored caches. */
class InMemoryAnalysisCache : AnalysisCache {
    private val entries = mutableMapOf<String, Pair<Long, PhotoAnalysis>>()

    val size: Int get() = entries.size

    override fun get(photo: PhotoInfo): PhotoAnalysis? =
        entries[photo.id]?.takeIf { (modifiedAt, _) -> modifiedAt == photo.modifiedAtMs }?.second

    override fun put(photo: PhotoInfo, analysis: PhotoAnalysis) {
        entries[photo.id] = photo.modifiedAtMs to analysis
    }

    override fun clear() = entries.clear()
}
