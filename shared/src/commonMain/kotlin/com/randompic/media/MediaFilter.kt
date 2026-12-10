package com.randompic.media

import kotlin.jvm.JvmInline

/**
 * A kind of picture the on-device classifier can recognize. A value, not an enum: the list depends
 * on the models available on each platform (decision D1) and grows without touching the filters.
 */
@JvmInline
value class PhotoCategory(val name: String) {
    companion object {
        val DOCUMENT = PhotoCategory("document")
        val RECEIPT = PhotoCategory("receipt")
        val WHITEBOARD = PhotoCategory("whiteboard")
        val SCREEN = PhotoCategory("screen")
    }
}

/** What classifying one photo found. Stays on the device. */
data class PhotoAnalysis(
    val categories: Set<PhotoCategory>,
    /**
     * False when the classifier could not look at the photo (it failed, and the photo is let in):
     * such an analysis is never remembered, so the photo is tried again next time.
     */
    val reliable: Boolean = true
)

/** Classifies one photo on the device, from a thumbnail. Costly: the selection calls it last. */
fun interface PhotoClassifier {
    suspend fun classify(photo: PhotoInfo): PhotoAnalysis

    /** The categories it can find: the only ones worth offering to leave out. */
    val categories: Set<PhotoCategory> get() = emptySet()

    /**
     * Names the model and its settings. A stored analysis made under another version is thrown
     * away ([StoredAnalysisCache]): change it with the model, its labels or its thresholds.
     */
    val version: String get() = "none"
}

/** No classifier on this phone: it finds nothing, so no photo is left out for its category. */
val NoClassifier: PhotoClassifier = PhotoClassifier { PhotoAnalysis(emptySet()) }

/**
 * One link of the import's filter chain (decision D1). A filter says whether a photo may enter the
 * game; the chain keeps a photo only if every filter does. Adding a filter is writing a new
 * implementation: no other filter, and not the selection, changes.
 *
 * Free filters read only [PhotoInfo] and run first. A filter that needs the classifier says so with
 * [needsAnalysis], and only then gets a non-null analysis.
 */
interface MediaFilter {
    val needsAnalysis: Boolean get() = false

    /** [analysis] is null unless [needsAnalysis] is true. */
    fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?): Boolean
}

/** Keeps photos taken between [fromMs] and [toMs], both included; an open end is null. */
data class PeriodFilter(val fromMs: Long? = null, val toMs: Long? = null) : MediaFilter {
    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?): Boolean {
        if (fromMs == null && toMs == null) return true
        val takenAt = photo.takenAtMs ?: return false
        return (fromMs == null || takenAt >= fromMs) && (toMs == null || takenAt <= toMs)
    }
}

/** Leaves out the photos of the albums (folders on Android) the player excluded. */
data class ExcludedAlbumsFilter(val albums: Set<String>) : MediaFilter {
    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) = photo.album !in albums
}

/** Leaves out screenshots. */
data object ScreenshotFilter : MediaFilter {
    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) = !photo.isScreenshot
}

/** Leaves out the photos taken with the front camera, where the platform tells. */
data object SelfieFilter : MediaFilter {
    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) = !photo.isSelfie
}

/** Leaves out photos the classifier puts in one of [categories] (documents, receipts…). */
data class ExcludedCategoriesFilter(val categories: Set<PhotoCategory>) : MediaFilter {
    override val needsAnalysis: Boolean get() = categories.isNotEmpty()

    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?): Boolean =
        analysis == null || analysis.categories.none { it in categories }
}

/** Keeps only the photos of the albums (folders on Android) the player chose. */
data class IncludedAlbumsFilter(val albums: Set<String>) : MediaFilter {
    override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) = photo.album in albums
}
