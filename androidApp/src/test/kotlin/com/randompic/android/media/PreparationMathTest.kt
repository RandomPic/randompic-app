package com.randompic.android.media

import android.media.ExifInterface
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The arithmetic of [AndroidMediaPreparer], on the JVM. Decoding itself is tested on a device. */
class PreparationMathTest {

    @Test
    fun subsamplingStaysAtOrAboveTheTarget() {
        assertEquals(2, sampleSizeFor(4_032, 3_024, 1_600, 1_200))
        assertEquals(4, sampleSizeFor(8_000, 6_000, 1_600, 1_200))
        assertEquals(1, sampleSizeFor(1_600, 1_200, 1_600, 1_200))
        assertEquals(1, sampleSizeFor(3_000, 2_000, 1_600, 1_067))
    }

    @Test
    fun everyExifOrientationHasItsTransform() {
        assertNull(orientationTransform(ExifInterface.ORIENTATION_NORMAL))
        assertNull(orientationTransform(ExifInterface.ORIENTATION_UNDEFINED))
        assertEquals(0f to true, orientationTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(180f to false, orientationTransform(ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(180f to true, orientationTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertEquals(270f to true, orientationTransform(ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(90f to false, orientationTransform(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(90f to true, orientationTransform(ExifInterface.ORIENTATION_TRANSVERSE))
        assertEquals(270f to false, orientationTransform(ExifInterface.ORIENTATION_ROTATE_270))
    }
}
