package com.randompic.media

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Decision D1: random draw, free filters first, classification last and remembered. */
class PhotoSelectionTest {

    private val day = 86_400_000L

    /** A gallery of [size] photos: every 5th is a document, every 7th a screenshot, every 11th in "Moi". */
    private class FakeGallery(size: Int, override val access: MediaAccess = MediaAccess.FULL) : MediaSource {
        val photos = MutableList(size) { i ->
            PhotoInfo(
                id = "p$i",
                uri = "content://media/$i",
                takenAtMs = i * 3_600_000L,
                modifiedAtMs = 1_000L,
                album = if (i % 11 == 0) "Moi" else "Camera",
                isScreenshot = i % 7 == 0
            )
        }

        override suspend fun listPhotos(): List<PhotoInfo> = photos.toList()
    }

    /** Recognizes the documents of [FakeGallery] and counts its calls. */
    private class CountingClassifier : PhotoClassifier {
        val classified = mutableListOf<String>()

        override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
            classified += photo.id
            val index = photo.id.removePrefix("p").toInt()
            return PhotoAnalysis(if (index % 5 == 0) setOf(PhotoCategory.DOCUMENT) else emptySet())
        }
    }

    private val noDocuments = ExcludedCategoriesFilter(setOf(PhotoCategory.DOCUMENT))

    private fun index(photo: PhotoInfo) = photo.id.removePrefix("p").toInt()

    @Test
    fun theMinimumIsReachedByAnalyzingASmallPartOfALargeGallery() = runTest {
        val gallery = FakeGallery(10_000)
        val classifier = CountingClassifier()
        val selection = PhotoSelection(gallery, listOf(ScreenshotFilter, noDocuments), classifier, InMemoryAnalysisCache(), Random(1))

        val result = selection.select(50)

        assertEquals(50, result.photos.size)
        assertEquals(50, result.photos.map { it.id }.toSet().size, "no photo twice")
        assertTrue(result.photos.none { it.isScreenshot || index(it) % 5 == 0 })
        assertTrue(result.analyzed < 150, "analyzed ${result.analyzed} of 10 000")
        assertEquals(result.analyzed, classifier.classified.size)
    }

    @Test
    fun screenshotsAreLeftOutBeforeAnyAnalysis() = runTest {
        val classifier = CountingClassifier()
        val selection = PhotoSelection(FakeGallery(2_000), listOf(ScreenshotFilter, noDocuments), classifier, InMemoryAnalysisCache(), Random(2))

        selection.select(100)

        assertTrue(classifier.classified.none { it.removePrefix("p").toInt() % 7 == 0 }, "a screenshot was classified")
    }

    @Test
    fun aSecondPassAnalyzesNothingNew() = runTest {
        val gallery = FakeGallery(5_000)
        val cache = InMemoryAnalysisCache()
        val classifier = CountingClassifier()
        val first = PhotoSelection(gallery, listOf(noDocuments), classifier, cache, Random(3)).select(50)
        classifier.classified.clear()

        val second = PhotoSelection(gallery, listOf(noDocuments), classifier, cache, Random(3)).select(50)

        assertEquals(first.photos, second.photos)
        assertEquals(0, second.analyzed)
        assertEquals(emptyList(), classifier.classified)
    }

    @Test
    fun onlyNewOrModifiedPhotosAreAnalyzedAgain() = runTest {
        val gallery = FakeGallery(200)
        val cache = InMemoryAnalysisCache()
        val classifier = CountingClassifier()
        PhotoSelection(gallery, listOf(noDocuments), classifier, cache, Random(4)).select(200)
        assertEquals(200, cache.size)
        classifier.classified.clear()

        gallery.photos[3] = gallery.photos[3].copy(modifiedAtMs = 2_000L)
        gallery.photos += PhotoInfo("p200", "content://media/200", takenAtMs = 0, modifiedAtMs = 1_000L)
        PhotoSelection(gallery, listOf(noDocuments), classifier, cache, Random(4)).select(500)

        assertEquals(setOf("p3", "p200"), classifier.classified.toSet())
    }

    @Test
    fun combinedFiltersAllApply() = runTest {
        val filters = listOf(
            PeriodFilter(fromMs = 10 * day, toMs = 20 * day),
            ExcludedAlbumsFilter(setOf("Moi")),
            ScreenshotFilter,
            noDocuments
        )
        val selection = PhotoSelection(FakeGallery(1_000), filters, CountingClassifier(), InMemoryAnalysisCache(), Random(5))

        val photos = selection.select(1_000).photos

        assertTrue(photos.isNotEmpty())
        for (photo in photos) {
            val i = index(photo)
            assertTrue(photo.takenAtMs!! in (10 * day)..(20 * day), "$i out of the period")
            assertTrue(i % 11 != 0 && i % 7 != 0 && i % 5 != 0, "$i should have been filtered")
        }
        // Every photo of the period that no filter rejects is there.
        val expected = (240..480).count { it % 11 != 0 && it % 7 != 0 && it % 5 != 0 }
        assertEquals(expected, photos.size)
    }

    @Test
    fun aShortGalleryGivesWhatItHas() = runTest {
        val selection = PhotoSelection(FakeGallery(30), listOf(noDocuments), CountingClassifier(), InMemoryAnalysisCache(), Random(6))

        val result = selection.select(50)

        assertEquals(24, result.photos.size)
        assertTrue(result.isShortOf(50))
    }

    // --- A varied pool, from the dates alone (spec §4, issue #204) -------------------------------

    /** 2026-01-01T00:00:00Z. */
    private val january2026 = 1_767_225_600_000L

    private class DatedGallery(val photos: List<PhotoInfo>) : MediaSource {
        override val access = MediaAccess.FULL
        override suspend fun listPhotos(): List<PhotoInfo> = photos
    }

    private fun dated(id: String, takenAtMs: Long?) = PhotoInfo(id, "content://media/$id", takenAtMs, modifiedAtMs = 1_000L)

    /** Eight photos within five seconds, then a hundred taken an hour apart. */
    private val burstAndDays = List(8) { dated("burst$it", january2026 + it * 700L) } +
        List(100) { dated("day$it", january2026 + (it + 1) * 3_600_000L) }

    @Test
    fun photosTakenSecondsApartCountAsOneMoment() = runTest {
        repeat(20) { seed ->
            val result = PhotoSelection(DatedGallery(burstAndDays), emptyList(), CountingClassifier(), InMemoryAnalysisCache(), Random(seed)).select(50)

            assertEquals(50, result.photos.size)
            assertTrue(result.photos.count { it.id.startsWith("burst") } <= 1, "seed $seed: one photo of the burst at most")
        }
    }

    @Test
    fun theOtherPhotosOfAMomentFillInRatherThanLeaveThePoolShort() = runTest {
        val gallery = DatedGallery(burstAndDays.take(10))
        val drawn = mutableListOf<PhotoInfo>()

        val result = PhotoSelection(gallery, emptyList(), CountingClassifier(), InMemoryAnalysisCache(), Random(8))
            .select(6, onChosen = { drawn += it })

        assertEquals(6, result.photos.size)
        assertEquals(result.photos, drawn, "each photo is told as it is drawn, the ones that fill in too")
        assertTrue(result.photos.map { it.id }.containsAll(listOf("day0", "day1")), "the separate moments first")
    }

    @Test
    fun aReplacementNeverSharesAMomentWithThePool() = runTest {
        val gallery = DatedGallery(burstAndDays.take(8) + dated("other", january2026 + 3_600_000L))
        repeat(20) { seed ->
            val result = PhotoSelection(gallery, emptyList(), CountingClassifier(), InMemoryAnalysisCache(), Random(seed))
                .select(1, alongside = listOf(gallery.photos[0]))

            assertEquals(listOf("other"), result.photos.map { it.id }, "seed $seed")
        }
    }

    @Test
    fun aBigMonthDoesNotFillThePool() = runTest {
        val tripInJanuary = List(3_000) { dated("trip$it", january2026 + it * 600_000L) }
        // About 45 photos a month from February to December, an hour apart.
        val restOfTheYear = List(500) { i ->
            val month = 1 + i % 11
            dated("rest$i", january2026 + (31L * month + 1) * day + (i / 11) * 3_600_000L)
        }
        val gallery = DatedGallery(tripInJanuary + restOfTheYear)

        val photos = PhotoSelection(gallery, emptyList(), CountingClassifier(), InMemoryAnalysisCache(), Random(9)).select(50).photos

        assertEquals(50, photos.size)
        assertTrue(photos.count { it.id.startsWith("trip") } <= 5, "January's share of 12 months, not 3 000 of 3 500")
        val months = photos.map { (it.takenAtMs!! - january2026) / (31 * day) }.toSet()
        assertEquals(12, months.size, "every month of the year")
    }

    @Test
    fun undatedPhotosMakeAGroupOfTheirOwn() = runTest {
        val gallery = DatedGallery(List(20) { dated("undated$it", null) } + List(20) { dated("march$it", january2026 + 60 * day + it * 3_600_000L) })

        val photos = PhotoSelection(gallery, emptyList(), CountingClassifier(), InMemoryAnalysisCache(), Random(10)).select(10).photos

        assertEquals(5, photos.count { it.takenAtMs == null }, "kept, and taken in turn with March")
        assertEquals(5, photos.count { it.takenAtMs != null })
    }

    @Test
    fun withoutCostlyFiltersNothingIsClassified() = runTest {
        val classifier = CountingClassifier()
        PhotoSelection(FakeGallery(500), listOf(ScreenshotFilter), classifier, InMemoryAnalysisCache(), Random(7)).select(50)

        assertEquals(emptyList(), classifier.classified)
    }

    /** A filter written for this test only: adding it changes no other filter, nor the selection. */
    private data class OnlyEvenIdsFilter(val enabled: Boolean = true) : MediaFilter {
        override fun accepts(photo: PhotoInfo, analysis: PhotoAnalysis?) =
            !enabled || photo.id.removePrefix("p").toInt() % 2 == 0
    }

    @Test
    fun aNewFilterPlugsIntoTheChainAsItIs() = runTest {
        val filters = listOf(ScreenshotFilter, noDocuments, OnlyEvenIdsFilter())
        val photos = PhotoSelection(FakeGallery(1_000), filters, CountingClassifier(), InMemoryAnalysisCache(), Random(8)).select(100).photos

        assertEquals(100, photos.size)
        assertTrue(photos.all { index(it) % 2 == 0 && index(it) % 7 != 0 && index(it) % 5 != 0 })
    }

    @Test
    fun thePickerFallbackGoesThroughTheSameSelection() = runTest {
        val picked = FakeGallery(60, MediaAccess.PICKER)

        val result = PhotoSelection(picked, listOf(noDocuments), CountingClassifier(), InMemoryAnalysisCache(), Random(9)).select(50)

        assertEquals(MediaAccess.PICKER, picked.access)
        assertEquals(48, result.photos.size)
    }
}
