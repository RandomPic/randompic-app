package com.randompic.app

import com.randompic.media.AnalysisCache
import com.randompic.media.MediaAccess
import com.randompic.media.MediaFilter
import com.randompic.media.MediaSource
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.media.PhotoSelection
import kotlinx.coroutines.Job

/**
 * A photo of the pool under review, as the screens show it. Its URI is where the thumbnail is read
 * and how the player turns it down: no file name, album or date to show (spec §4).
 */
data class ReviewPhoto(
    val uri: String,
    /** Drawn to replace a photo turned down, or one that a changed filter now leaves out. */
    val isNew: Boolean = false
)

/**
 * The photos the player reviews before any of them is sent (decision D1, amended on 13 Dec. 2026):
 * they can turn a photo down, never pick one.
 */
data class PhotoReview(
    val photos: List<ReviewPhoto>,
    /** The photos the pool should hold to reach the session's minimum. */
    val wanted: Int,
    /** True while photos are being drawn: the screens wait before confirming. */
    val drawing: Boolean = false,
    /** True when "undo" would put back the last photo turned down. */
    val canUndo: Boolean = false,
    /** True for the new photos of a renewal, reviewed alone before they join the pool. */
    val renewal: Boolean = false
)

/**
 * The renewal threshold (decision D1, amended on 18 Dec. 2026): a third of the player's pool has
 * been shown in the session, and the lobby offers to add new photos. Accepting is up to the player.
 */
data class RenewalOffer(
    /** The player's photos shown since the pool was last renewed, all of the session the first time. */
    val shownPhotos: Int,
    /** The new photos accepting would draw: as many as were shown, within the cap per player. */
    val newPhotos: Int
)

/**
 * The pool under review (decision D1, amended on 13 Dec. 2026). Photos come at random from the
 * gallery, or as the player picked them in the system picker. A photo turned down is replaced by
 * another drawn at random with the same filters: never one turned down before, one already in the
 * pool, or one sent earlier in the session. Nothing here is prepared or sent: confirming the review
 * does that, in [GameController].
 *
 * Not thread-safe: the controller runs one change at a time.
 */
internal class PoolUnderReview(
    /** Null when the photos come from the system picker only: nothing to draw replacements from. */
    gallery: MediaSource?,
    private val classifier: PhotoClassifier,
    private val cache: AnalysisCache,
    val wanted: Int,
    /** True for a photo sent earlier in the session. */
    private val alreadySent: (String) -> Boolean,
    /** The gallery photos sent earlier in the session: a new photo never shares their moment. */
    private val sentFromGallery: List<PhotoInfo>,
    /** The photos turned down in the session: they never come back, in this review or the next. */
    private val turnedDown: MutableSet<String>,
    /** The new photos of a renewal (spec §4), reviewed alone. */
    val renewal: Boolean = false
) {
    /** A photo of the pool; [info] is null for one picked in the system picker. */
    private class Entry(val uri: String, val info: PhotoInfo?, val isNew: Boolean)

    private class TurnedDown(val entry: Entry, val index: Int, val replacement: Entry?)

    private val gallery = gallery?.let(::ListedOnce)
    private val entries = mutableListOf<Entry>()
    private val undoable = ArrayDeque<TurnedDown>()

    /** Changes waiting or running: the screens show the review as drawing until they are done. */
    var pending = 0

    /** Every change started, to stop them with [stop]. */
    val changes = mutableListOf<Job>()

    /** The review is closed: a draw still sorting photos must not hold up the next review. */
    fun stop() = changes.forEach { it.cancel() }

    val size: Int get() = entries.size

    val uris: List<String> get() = entries.map { it.uri }

    /** The pool's photos that came from the gallery, as listed. */
    val galleryPhotos: List<PhotoInfo> get() = entries.mapNotNull { it.info }

    fun state() = PhotoReview(
        photos = entries.map { ReviewPhoto(it.uri, it.isNew) },
        wanted = wanted,
        drawing = pending > 0,
        canUndo = undoable.isNotEmpty(),
        renewal = renewal
    )

    /**
     * Draws up to [count] photos from the gallery that [filters] keep. Each one joins the pool as
     * soon as it is found, then [onDrawn] runs. Returns how many it found.
     */
    suspend fun draw(count: Int, filters: List<MediaFilter>, onDrawn: () -> Unit): Int =
        drawFromGallery(count, filters) { photo ->
            entries += Entry(photo.uri, photo, isNew = false)
            onDrawn()
        }.size

    /** Adds the photos the player picked in the system picker: they show as picked, never as new. */
    fun addPicked(uris: List<String>) {
        for (uri in uris.distinct()) {
            if (alreadySent(uri) || entries.any { it.uri == uri }) continue
            turnedDown -= uri
            entries += Entry(uri, info = null, isNew = false)
        }
    }

    /**
     * Turns the photo at [uri] down and puts a new photo from the gallery in its place. Returns
     * false when the gallery had none left: the pool then has one photo less. A photo the player
     * picked themselves is only taken out.
     */
    suspend fun turnDown(uri: String, filters: List<MediaFilter>): Boolean {
        val index = entries.indexOfFirst { it.uri == uri }
        if (index < 0) return true
        val entry = entries[index]
        turnedDown += uri
        val replacement = entry.info?.let { drawFromGallery(1, filters).firstOrNull() }
            ?.let { Entry(it.uri, it, isNew = true) }
        if (replacement != null) entries[index] = replacement else entries.removeAt(index)
        undoable.addLast(TurnedDown(entry, index, replacement))
        return replacement != null || entry.info == null
    }

    /** Puts back the last photo turned down, in place of its replacement. False if there is none. */
    fun undo(): Boolean {
        val last = undoable.removeLastOrNull() ?: return false
        turnedDown -= last.entry.uri
        val at = last.replacement?.let { replacement -> entries.indexOfFirst { it.uri == replacement.uri } } ?: -1
        if (at >= 0) entries[at] = last.entry else entries.add(minOf(last.index, entries.size), last.entry)
        return true
    }

    /**
     * The player changed a filter: only the gallery photos that [filters] now leave out are replaced,
     * each by a new one. Returns false when the gallery could not replace them all. Undo then starts
     * over: a photo turned down earlier could be one the new filters leave out.
     */
    suspend fun applyFilters(filters: List<MediaFilter>): Boolean {
        undoable.clear()
        val check = PhotoSelection(EmptySource, filters, classifier, cache)
        val excluded = entries.filter { entry -> entry.info != null && !check.keeps(entry.info) }
        var replacedAll = true
        for (entry in excluded) {
            val index = entries.indexOf(entry)
            val replacement = drawFromGallery(1, filters).firstOrNull()
            if (replacement != null) {
                entries[index] = Entry(replacement.uri, replacement, isNew = true)
            } else {
                entries.removeAt(index)
                replacedAll = false
            }
        }
        cache.save()
        return replacedAll
    }

    private suspend fun drawFromGallery(
        count: Int,
        filters: List<MediaFilter>,
        onDrawn: (PhotoInfo) -> Unit = {}
    ): List<PhotoInfo> {
        val source = gallery ?: return emptyList()
        val drawnBefore = object : MediaFilter {
            override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) =
                photo.uri !in turnedDown && !alreadySent(photo.uri) && entries.none { it.uri == photo.uri }
        }
        return PhotoSelection(source, listOf(drawnBefore) + filters, classifier, cache)
            .select(count, alongside = sentFromGallery + galleryPhotos, onChosen = onDrawn).photos
    }

    /** The gallery as it was at the first draw: a replacement does not read it all again. */
    private class ListedOnce(private val source: MediaSource) : MediaSource {
        private var photos: List<PhotoInfo>? = null
        override val access: MediaAccess get() = source.access
        override suspend fun listPhotos(): List<PhotoInfo> = photos ?: source.listPhotos().also { photos = it }
    }

    private object EmptySource : MediaSource {
        override val access = MediaAccess.PICKER
        override suspend fun listPhotos(): List<PhotoInfo> = emptyList()
    }
}
