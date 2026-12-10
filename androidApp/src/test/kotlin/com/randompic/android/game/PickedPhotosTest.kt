package com.randompic.android.game

import org.junit.Test
import kotlin.test.assertEquals

class PickedPhotosTest {

    @Test
    fun eachNewPhotoGetsItsOwnId() {
        var next = 0
        val photos = PickedPhotos { "id${next++}" }

        assertEquals(mapOf("id0" to "content://a", "id1" to "content://b"), photos.add(listOf("content://a", "content://b")))
        assertEquals(mapOf("id2" to "content://c"), photos.add(listOf("content://b", "content://c", "content://c")))
    }
}
