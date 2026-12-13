package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The player's free filters (decision D1, issue #35) and the chain they stand for. */
class ImportFiltersTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1_000
    private val photo = PhotoInfo("p", "content://p", takenAtMs = now - day, modifiedAtMs = 0, album = "Camera")

    private fun ImportFilters.keeps(p: PhotoInfo) = chain(now).all { it.accepts(p, null) }

    @Test
    fun byDefaultOnlyScreenshotsAreLeftOut() {
        val filters = ImportFilters()

        // Among the free filters; the classifier's categories are checked below.
        assertEquals(listOf<MediaFilter>(ScreenshotFilter), filters.chain(now).filterNot { it.needsAnalysis })
        assertTrue(filters.keeps(photo.copy(takenAtMs = null, album = null)))
        assertFalse(filters.keeps(photo.copy(isScreenshot = true)))
    }

    @Test
    fun selfiesAreLeftOutOnlyWhenThePlayerAsks() {
        val selfie = photo.copy(isSelfie = true)

        assertTrue(ImportFilters().keeps(selfie), "kept by default")
        assertFalse(ImportFilters(excludeSelfies = true).keeps(selfie))
        assertTrue(ImportFilters(excludeSelfies = true).keeps(photo))
    }

    @Test
    fun screenshotsCanBeKept() {
        assertTrue(ImportFilters(excludeScreenshots = false).keeps(photo.copy(isScreenshot = true)))
    }

    @Test
    fun thePeriodCountsBackFromTheImport() {
        val lastYear = ImportFilters(period = ImportPeriod.LAST_YEAR)

        assertTrue(lastYear.keeps(photo.copy(takenAtMs = now - 365 * day)))
        assertFalse(lastYear.keeps(photo.copy(takenAtMs = now - 366 * day)))
        assertFalse(lastYear.keeps(photo.copy(takenAtMs = null)), "an undated photo cannot prove its date")
        assertTrue(ImportFilters(period = ImportPeriod.LAST_3_YEARS).keeps(photo.copy(takenAtMs = now - 3 * 365 * day)))
        assertFalse(ImportFilters(period = ImportPeriod.LAST_MONTH).keeps(photo.copy(takenAtMs = now - 31 * day)))
    }

    @Test
    fun onlyTheChosenAlbumsOrAllButThem() {
        val only = ImportFilters(albumChoice = AlbumChoice.ONLY, chosenAlbums = setOf("Camera"))
        val except = ImportFilters(albumChoice = AlbumChoice.EXCEPT, chosenAlbums = setOf("Camera"))

        assertTrue(only.keeps(photo))
        assertFalse(only.keeps(photo.copy(album = "WhatsApp")))
        assertFalse(except.keeps(photo))
        assertTrue(except.keeps(photo.copy(album = "WhatsApp")))
    }

    @Test
    fun chosenAlbumsAreIgnoredWhenEveryAlbumIsAllowed() {
        val all = ImportFilters(albumChoice = AlbumChoice.ALL, chosenAlbums = setOf("Camera"))

        assertTrue(all.keeps(photo))
        assertEquals(listOf<MediaFilter>(ScreenshotFilter), all.chain(now).filterNot { it.needsAnalysis })
        assertEquals(
            listOf<MediaFilter>(),
            ImportFilters(albumChoice = AlbumChoice.EXCEPT, excludeScreenshots = false, excludedCategories = emptySet()).chain(now)
        )
    }

    @Test
    fun documentsAndScreensFoundByTheClassifierAreLeftOutByDefault() {
        val filters = ImportFilters()
        val document = PhotoAnalysis(setOf(PhotoCategory.DOCUMENT))

        assertEquals(ExcludedCategoriesFilter(setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN)), filters.chain(now).single { it.needsAnalysis })
        assertFalse(filters.chain(now).all { it.accepts(photo, document) })
        assertTrue(ImportFilters(excludedCategories = emptySet()).chain(now).all { it.accepts(photo, document) })
    }

    @Test
    fun albumNamesNeverShowInTheSettingsText() {
        val text = ImportFilters(albumChoice = AlbumChoice.EXCEPT, chosenAlbums = setOf("Private stuff", "Camera")).toString()

        assertFalse("Private stuff" in text, text)
        assertFalse("Camera" in text, text)
        assertTrue("chosenAlbums=2" in text, text)
    }

    @Test
    fun albumsAreListedLargestFirstWithTheirCounts() {
        val photos = listOf("Camera", "WhatsApp", "Camera", null, "Camera", "Amsterdam", "WhatsApp")
            .mapIndexed { i, album -> photo.copy(id = "p$i", album = album) }

        assertEquals(
            listOf(AlbumSummary("Camera", 3), AlbumSummary("WhatsApp", 2), AlbumSummary("Amsterdam", 1)),
            albumsOf(photos)
        )
    }
}
