package com.randompic.media

/** How far a [GalleryAnalyzer] run went. */
data class AnalysisProgress(
    /** Photos analyzed by this run. */
    val analyzed: Int,
    /** Photos that had no analysis of their current version when the run started. */
    val toAnalyze: Int,
    /** True when the run stopped because the classifier could not look at a photo. */
    val classifierFailed: Boolean = false
) {
    val done: Boolean get() = analyzed == toAnalyze
}

/**
 * Analyzes the gallery ahead of the import, while the player waits in the lobby (decision D1,
 * issue #37). Only the photos without an analysis of their current version are classified, so a
 * second run without new photos analyzes nothing.
 *
 * The photos that [priority] keeps (the player's free filters) go first, newest first: those are
 * the ones the import draws from. The cache is saved every [saveEvery] photos and when the run
 * ends, cancelled or not, so a stopped run keeps its work. A photo the classifier cannot look at
 * stops the run: a broken classifier should not drain the battery over the whole gallery.
 */
class GalleryAnalyzer(
    private val source: MediaSource,
    private val classifier: PhotoClassifier,
    private val cache: AnalysisCache,
    private val saveEvery: Int = 25
) {
    init {
        require(saveEvery > 0) { "saveEvery must be positive: $saveEvery" }
    }

    suspend fun analyze(
        priority: List<MediaFilter> = emptyList(),
        onProgress: (AnalysisProgress) -> Unit = {}
    ): AnalysisProgress {
        val photos = source.listPhotos()
        // A partly shared gallery hides the other photos: keep their analyses for later.
        if (source.access == MediaAccess.FULL) cache.retainOnly(photos.mapTo(HashSet()) { it.id })
        val freePriority = priority.filterNot { it.needsAnalysis }
        val todo = photos.filter { cache.get(it) == null }
            .sortedWith(
                compareByDescending<PhotoInfo> { photo -> freePriority.all { it.accepts(photo, null) } }
                    .thenByDescending { it.takenAtMs ?: it.modifiedAtMs }
            )
        var progress = AnalysisProgress(0, todo.size)
        onProgress(progress)
        try {
            for (photo in todo) {
                val analysis = classifier.classify(photo)
                if (!analysis.reliable) {
                    progress = progress.copy(classifierFailed = true)
                    break
                }
                cache.put(photo, analysis)
                progress = progress.copy(analyzed = progress.analyzed + 1)
                if (progress.analyzed % saveEvery == 0) cache.save()
                onProgress(progress)
            }
        } finally {
            cache.save()
        }
        if (progress.classifierFailed) onProgress(progress)
        return progress
    }
}
