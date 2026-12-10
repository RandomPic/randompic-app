package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PreparedSizeTest {

    @Test
    fun aLargeLandscapePhotoIsScaledToTheMaximumSide() {
        assertEquals(PixelSize(1_600, 1_200), preparedSize(4_032, 3_024))
    }

    @Test
    fun aLargePortraitPhotoIsScaledToTheMaximumSide() {
        assertEquals(PixelSize(1_200, 1_600), preparedSize(3_024, 4_032))
    }

    @Test
    fun aSmallPhotoIsNeverScaledUp() {
        assertEquals(PixelSize(800, 600), preparedSize(800, 600))
        assertEquals(PixelSize(1_600, 1_600), preparedSize(1_600, 1_600))
    }

    @Test
    fun aVeryThinPanoramaKeepsAtLeastOnePixel() {
        assertEquals(PixelSize(1_600, 1), preparedSize(40_000, 3))
    }

    @Test
    fun anEmptyImageIsRefused() {
        assertFailsWith<IllegalArgumentException> { preparedSize(0, 10) }
    }
}
