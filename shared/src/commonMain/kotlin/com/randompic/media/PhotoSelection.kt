package com.randompic.media

import kotlin.random.Random

/** What [PhotoSelection.select] chose, and what it cost. */
data class SelectedPhotos(
    val photos: List<PhotoInfo>,
    /** Photos looked at before reaching the count, the chosen ones included. */
    val examined: Int,
    /** Photos the classifier had to analyze, cache hits excluded. */
    val analyzed: Int
) {
    /** True when the source ran out before the requested count. */
    fun isShortOf(count: Int): Boolean = photos.size < count
}

/**
 * Chooses the photos a player brings to the game (decision D1): draw photos at random from the
 * source and keep those the filter chain accepts, until the count is reached, rather than
 * analyzing the whole gallery. Free filters run first; the classifier runs only on a photo every
 * free filter kept, and only when the cache has no analysis of its current version.
 */
class PhotoSelection(
    private val source: MediaSource,
    private val filters: List<MediaFilter>,
    private val classifier: PhotoClassifier,
    private val cache: AnalysisCache,
    private val random: Random = Random.Default
) {
    private val freeFilters = filters.filterNot { it.needsAnalysis }
    private val costlyFilters = filters.filter { it.needsAnalysis }

    suspend fun select(count: Int): SelectedPhotos {
        require(count > 0) { "count must be positive: $count" }
        val chosen = mutableListOf<PhotoInfo>()
        var examined = 0
        var analyzed = 0
        for (photo in source.listPhotos().shuffled(random)) {
            if (chosen.size == count) break
            examined++
            if (freeFilters.any { !it.accepts(photo, null) }) continue
            if (costlyFilters.isNotEmpty()) {
                val analysis = cache.get(photo) ?: classifier.classify(photo).also {
                    analyzed++
                    cache.put(photo, it)
                }
                if (costlyFilters.any { !it.accepts(photo, analysis) }) continue
            }
            chosen += photo
        }
        if (analyzed > 0) cache.save()
        return SelectedPhotos(chosen, examined, analyzed)
    }
}
