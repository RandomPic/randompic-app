package com.randompic.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PickedPhotosTest {

    @Test
    fun eachNewPhotoGetsItsOwnId() {
        var next = 0
        val photos = PickedPhotos { "id${next++}" }

        assertEquals(mapOf("id0" to "content://a", "id1" to "content://b"), photos.add(listOf("content://a", "content://b")))
        assertEquals(mapOf("id2" to "content://c"), photos.add(listOf("content://b", "content://c", "content://c")))
    }

    @Test
    fun aForgottenPhotoCanBePickedAgain() {
        var next = 0
        val photos = PickedPhotos { "id${next++}" }
        photos.add(listOf("content://a", "content://b"))

        photos.forget("content://a")

        assertFalse("content://a" in photos)
        assertEquals(mapOf("id2" to "content://a"), photos.add(listOf("content://a", "content://b")))
    }
}
