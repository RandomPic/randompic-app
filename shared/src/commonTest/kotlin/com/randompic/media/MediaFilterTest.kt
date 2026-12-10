package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaFilterTest {

    private val photo = PhotoInfo("p1", "content://1", takenAtMs = 1_000, modifiedAtMs = 1)

    @Test
    fun thePeriodIncludesBothEnds() {
        assertTrue(PeriodFilter(1_000, 2_000).accepts(photo, null))
        assertTrue(PeriodFilter(0, 1_000).accepts(photo, null))
        assertFalse(PeriodFilter(1_001, null).accepts(photo, null))
        assertFalse(PeriodFilter(null, 999).accepts(photo, null))
    }

    @Test
    fun aPhotoWithoutDateIsLeftOutOnlyWhenAPeriodIsSet() {
        val undated = photo.copy(takenAtMs = null)
        assertTrue(PeriodFilter().accepts(undated, null))
        assertFalse(PeriodFilter(fromMs = 0).accepts(undated, null))
    }

    @Test
    fun excludedAlbumsScreenshotsAndSelfiesAreLeftOut() {
        assertFalse(ExcludedAlbumsFilter(setOf("Moi")).accepts(photo.copy(album = "Moi"), null))
        assertTrue(ExcludedAlbumsFilter(setOf("Moi")).accepts(photo.copy(album = "Camera"), null))
        assertTrue(ExcludedAlbumsFilter(setOf("Moi")).accepts(photo, null))
        assertFalse(ScreenshotFilter.accepts(photo.copy(isScreenshot = true), null))
        assertFalse(SelfieFilter.accepts(photo.copy(isSelfie = true), null))
        assertTrue(SelfieFilter.accepts(photo, null))
    }

    @Test
    fun includedAlbumsKeepOnlyTheirPhotos() {
        assertTrue(IncludedAlbumsFilter(setOf("Camera")).accepts(photo.copy(album = "Camera"), null))
        assertFalse(IncludedAlbumsFilter(setOf("Camera")).accepts(photo.copy(album = "Moi"), null))
        assertFalse(IncludedAlbumsFilter(setOf("Camera")).accepts(photo, null), "no album, not chosen")
    }

    @Test
    fun onlyTheCategoriesFilterNeedsTheClassifier() {
        assertFalse(PeriodFilter().needsAnalysis)
        assertFalse(ScreenshotFilter.needsAnalysis)
        assertTrue(ExcludedCategoriesFilter(setOf(PhotoCategory.DOCUMENT)).needsAnalysis)
        assertFalse(ExcludedCategoriesFilter(emptySet()).needsAnalysis, "an empty exclusion costs nothing")
    }

    @Test
    fun excludedCategoriesAreLeftOut() {
        val filter = ExcludedCategoriesFilter(setOf(PhotoCategory.DOCUMENT, PhotoCategory.RECEIPT))
        assertFalse(filter.accepts(photo, PhotoAnalysis(setOf(PhotoCategory.RECEIPT))))
        assertTrue(filter.accepts(photo, PhotoAnalysis(setOf(PhotoCategory("cat")))))
        assertTrue(filter.accepts(photo, PhotoAnalysis(emptySet())))
    }
}
