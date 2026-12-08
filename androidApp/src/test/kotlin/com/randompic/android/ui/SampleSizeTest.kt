package com.randompic.android.ui

import org.junit.Test
import kotlin.test.assertEquals

class SampleSizeTest {

    @Test
    fun aPhotoIsHalvedWhileItStaysAtLeastAsLargeAsTheScreenNeeds() {
        assertEquals(1, sampleSizeFor(longestSide = 1_000, maxSide = 2_048))
        assertEquals(1, sampleSizeFor(longestSide = 4_095, maxSide = 2_048))
        assertEquals(2, sampleSizeFor(longestSide = 4_096, maxSide = 2_048))
        assertEquals(4, sampleSizeFor(longestSide = 12_000, maxSide = 2_048))
    }
}
