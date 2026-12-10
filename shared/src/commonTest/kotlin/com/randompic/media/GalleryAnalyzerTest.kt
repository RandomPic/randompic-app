package com.randompic.media

import com.randompic.media.StoredAnalysisCacheTest.MemoryStore
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** Issue #37: the lobby analyzes the gallery ahead of the import, once per photo version. */
class GalleryAnalyzerTest {

    private class Gallery(var photos: List<PhotoInfo>, override val access: MediaAccess = MediaAccess.FULL) : MediaSource {
        override suspend fun listPhotos(): List<PhotoInfo> = photos
    }

    /** Finds a document in every 4th photo, and records the order it was asked in. */
    private open class RecordingClassifier : PhotoClassifier {
        val classified = mutableListOf<String>()

        override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
            classified += photo.id
            val index = photo.id.removePrefix("p").toInt()
            return PhotoAnalysis(if (index % 4 == 0) setOf(PhotoCategory.DOCUMENT) else emptySet())
        }
    }

    private fun photo(i: Int, modifiedAtMs: Long = 1_000L, album: String = "Camera") = PhotoInfo(
        id = "p$i",
        uri = "content://media/$i",
        takenAtMs = i * 60_000L,
        modifiedAtMs = modifiedAtMs,
        album = album
    )

    @Test
    fun aSecondLaunchWithoutNewPhotosAnalyzesNothing() = runTest {
        val store = MemoryStore()
        val gallery = Gallery(List(30) { photo(it) })

        val first = GalleryAnalyzer(gallery, RecordingClassifier(), StoredAnalysisCache(store, "v1")).analyze()
        val classifier = RecordingClassifier()
        val second = GalleryAnalyzer(gallery, classifier, StoredAnalysisCache(store, "v1")).analyze()

        assertEquals(AnalysisProgress(30, 30), first)
        assertEquals(AnalysisProgress(0, 0), second)
        assertTrue(classifier.classified.isEmpty())
    }

    @Test
    fun onlyAddedOrModifiedPhotosAreAnalyzedAgain() = runTest {
        val store = MemoryStore()
        val gallery = Gallery(List(10) { photo(it) })
        GalleryAnalyzer(gallery, RecordingClassifier(), StoredAnalysisCache(store, "v1")).analyze()

        gallery.photos = gallery.photos.map { if (it.id == "p3") it.copy(modifiedAtMs = 5_000L) else it } + photo(10)
        val classifier = RecordingClassifier()
        GalleryAnalyzer(gallery, classifier, StoredAnalysisCache(store, "v1")).analyze()

        assertEquals(setOf("p3", "p10"), classifier.classified.toSet())
    }

    @Test
    fun thePhotosTheFiltersKeepGoFirstNewestFirst() = runTest {
        val gallery = Gallery(List(6) { photo(it, album = if (it % 2 == 0) "Camera" else "WhatsApp") })
        val classifier = RecordingClassifier()

        GalleryAnalyzer(gallery, classifier, InMemoryAnalysisCache())
            .analyze(priority = listOf(IncludedAlbumsFilter(setOf("Camera"))))

        assertEquals(listOf("p4", "p2", "p0", "p5", "p3", "p1"), classifier.classified)
    }

    @Test
    fun aStoppedRunKeepsWhatItAnalyzed() = runTest {
        val store = MemoryStore()
        val gallery = Gallery(List(100) { photo(it) })
        val blocked = CompletableDeferred<Unit>()
        val classifier = object : RecordingClassifier() {
            override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
                if (classified.size == 40) blocked.await()
                return super.classify(photo)
            }
        }

        val run = launch {
            GalleryAnalyzer(gallery, classifier, StoredAnalysisCache(store, "v1"), saveEvery = 25).analyze()
        }
        testScheduler.advanceUntilIdle()
        run.cancel()
        run.join()

        val relaunched = StoredAnalysisCache(store, "v1")
        assertEquals(40, relaunched.size, "every photo analyzed before the stop is saved, not only the first 25")
    }

    @Test
    fun aFailingClassifierStopsTheRunWithoutRememberingTheFailure() = runTest {
        val cache = InMemoryAnalysisCache()
        val gallery = Gallery(List(20) { photo(it) })
        var calls = 0
        val failing = PhotoClassifier {
            calls++
            PhotoAnalysis(emptySet(), reliable = calls < 3)
        }

        val progress = GalleryAnalyzer(gallery, failing, cache).analyze()

        assertTrue(progress.classifierFailed)
        assertEquals(2, progress.analyzed)
        assertEquals(3, calls, "the run stops at the first failure")
        assertEquals(2, cache.size)
        assertFalse(progress.done)
    }

    @Test
    fun deletedPhotosAreForgottenOnlyWhenTheWholeGalleryIsVisible() = runTest {
        val cache = InMemoryAnalysisCache()
        val all = List(5) { photo(it) }
        GalleryAnalyzer(Gallery(all), RecordingClassifier(), cache).analyze()

        GalleryAnalyzer(Gallery(all.take(2), MediaAccess.LIMITED), RecordingClassifier(), cache).analyze()
        assertEquals(5, cache.size, "photos hidden by a partial share keep their analysis")

        GalleryAnalyzer(Gallery(all.take(2)), RecordingClassifier(), cache).analyze()
        assertEquals(2, cache.size)
        assertNull(cache.get(all[4]))
    }

    @Test
    fun anImportAfterTheLobbyAnalysisClassifiesNothing() = runTest {
        val gallery = Gallery(List(200) { photo(it) })
        val cache = InMemoryAnalysisCache()
        GalleryAnalyzer(gallery, RecordingClassifier(), cache).analyze()

        val classifier = RecordingClassifier()
        val selection = PhotoSelection(
            gallery,
            listOf(ExcludedCategoriesFilter(setOf(PhotoCategory.DOCUMENT))),
            classifier,
            cache,
            Random(7)
        )
        val result = selection.select(50)

        assertEquals(50, result.photos.size)
        assertEquals(0, result.analyzed)
        assertTrue(classifier.classified.isEmpty())
        assertTrue(result.photos.none { it.id.removePrefix("p").toInt() % 4 == 0 })
    }
}
