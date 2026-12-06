package com.randompic

import kotlin.test.Test
import kotlin.test.assertEquals

class RandomPicTest {
    @Test
    fun appNameIsRandomPic() {
        assertEquals("RandomPic", RandomPic.APP_NAME)
    }
}
