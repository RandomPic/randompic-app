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

/** Photos taken closer than this to each other make one moment (spec §4): a burst, ten tries of a selfie. */
const val DEFAULT_MOMENT_GAP_MS: Long = 10_000

/**
 * Chooses the photos a player brings to the game (decision D1): draw photos at random from the
 * source and keep those the filter chain accepts, until the count is reached, rather than
 * analyzing the whole gallery. Free filters run first; the classifier runs only on a photo every
 * free filter kept, and only when the cache has no analysis of its current version.
 *
 * The draw keeps the pool varied from the photos' dates alone (spec §4, "Sampling"):
 * - **one photo per moment**: photos taken less than [momentGapMs] apart count as one, so the same
 *   scene does not come up several times; other photos of a moment only fill in when the gallery
 *   has nothing else to give;
 * - **periods spread out**: the gallery is split by month, and the draw takes one photo at random
 *   from each month in turn, so that a trip of 3 000 photos does not fill the whole pool. Photos
 *   without a date make a group of their own.
 */
class PhotoSelection(
    private val source: MediaSource,
    private val filters: List<MediaFilter>,
    private val classifier: PhotoClassifier,
    private val cache: AnalysisCache,
    private val random: Random = Random.Default,
    private val momentGapMs: Long = DEFAULT_MOMENT_GAP_MS
) {
    private val freeFilters = filters.filterNot { it.needsAnalysis }
    private val costlyFilters = filters.filter { it.needsAnalysis }

    /**
     * Draws up to [count] photos. The moments of [alongside], photos already in the pool, count as
     * taken: a replacement does not bring back the scene of a photo the pool holds. Each photo goes
     * to [onChosen] as soon as it is drawn: with a classifier, the whole draw can take a while.
     */
    suspend fun select(
        count: Int,
        alongside: Collection<PhotoInfo> = emptyList(),
        onChosen: (PhotoInfo) -> Unit = {}
    ): SelectedPhotos {
        require(count > 0) { "count must be positive: $count" }
        val photos = source.listPhotos()
        val momentOf = moments(photos + alongside.filter { kept -> photos.none { it.id == kept.id } })
        val takenMoments = alongside.mapNotNullTo(mutableSetOf()) { momentOf[it.id] }
        val chosen = mutableListOf<PhotoInfo>()
        val sameMoment = mutableListOf<PhotoInfo>()
        var examined = 0
        var analyzed = 0
        for (photo in spreadOverMonths(photos)) {
            if (chosen.size == count) break
            examined++
            val moment = momentOf.getValue(photo.id)
            if (moment in takenMoments) {
                sameMoment += photo
                continue
            }
            if (accepts(photo) { analyzed++ }) {
                chosen += photo
                takenMoments += moment
                onChosen(photo)
            }
        }
        // Short of photos: the other photos of a moment fill in rather than leave the pool short.
        for (photo in sameMoment) {
            if (chosen.size == count) break
            if (accepts(photo) { analyzed++ }) {
                chosen += photo
                onChosen(photo)
            }
        }
        if (analyzed > 0) cache.save()
        return SelectedPhotos(chosen, examined, analyzed)
    }

    /**
     * True when every filter keeps [photo], with the same order and cache as [select]: for a photo
     * drawn earlier, when the player changes a filter. Leaves saving the cache to the caller.
     */
    suspend fun keeps(photo: PhotoInfo): Boolean = accepts(photo) {}

    private suspend inline fun accepts(photo: PhotoInfo, onAnalyzed: () -> Unit): Boolean {
        if (freeFilters.any { !it.accepts(photo, null) }) return false
        if (costlyFilters.isEmpty()) return true
        val analysis = cache.get(photo) ?: classifier.classify(photo).also {
            onAnalyzed()
            cache.put(photo, it)
        }
        return costlyFilters.all { it.accepts(photo, analysis) }
    }

    /**
     * Every photo, one month at a time: each turn visits the months in a new random order and takes
     * one photo at random from each, until all are visited. Months by UTC date; undated photos
     * make one more group.
     */
    private fun spreadOverMonths(photos: List<PhotoInfo>): Sequence<PhotoInfo> = sequence {
        val months = photos.groupBy { photo -> photo.takenAtMs?.let(::monthOf) }
            .values.map { it.shuffled(random).toMutableList() }.toMutableList()
        while (months.isNotEmpty()) {
            months.shuffle(random)
            for (month in months) yield(month.removeAt(month.lastIndex))
            months.removeAll { it.isEmpty() }
        }
    }

    /**
     * Each photo's moment, by photo id: dated photos sorted by time, a new moment wherever two are
     * [momentGapMs] or more apart. An undated photo is a moment of its own.
     */
    private fun moments(photos: List<PhotoInfo>): Map<String, Int> {
        val momentOf = HashMap<String, Int>(photos.size)
        var moment = 0
        var previousMs: Long? = null
        for (photo in photos.filter { it.takenAtMs != null }.sortedBy { it.takenAtMs }) {
            val takenAtMs = photo.takenAtMs!!
            if (previousMs == null || takenAtMs - previousMs >= momentGapMs) moment++
            momentOf[photo.id] = moment
            previousMs = takenAtMs
        }
        for (photo in photos) if (photo.takenAtMs == null) momentOf[photo.id] = ++moment
        return momentOf
    }

    private companion object {
        const val DAY_MS = 86_400_000L

        /** The month of [ms] since the epoch, in UTC, as year × 12 + month (civil calendar, H. Hinnant). */
        fun monthOf(ms: Long): Long {
            val z = ms.floorDiv(DAY_MS) + 719_468
            val era = (if (z >= 0) z else z - 146_096) / 146_097
            val dayOfEra = z - era * 146_097
            val yearOfEra = (dayOfEra - dayOfEra / 1_460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
            val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
            val shifted = (5 * dayOfYear + 2) / 153
            val month = if (shifted < 10) shifted + 3 else shifted - 9
            val year = yearOfEra + era * 400 + if (month <= 2) 1 else 0
            return year * 12 + month - 1
        }
    }
}
