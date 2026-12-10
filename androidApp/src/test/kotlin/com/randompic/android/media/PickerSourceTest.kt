package com.randompic.android.media

import com.randompic.media.MediaAccess
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class PickerSourceTest {

    @Test
    fun thePickedPhotosAreListedOnceEach() = runTest {
        val source = PickerSource(listOf("content://picker/1", "content://picker/2", "content://picker/1"))

        val photos = source.listPhotos()

        assertEquals(MediaAccess.PICKER, source.access)
        assertEquals(listOf("content://picker/1", "content://picker/2"), photos.map { it.uri })
        assertEquals(photos.map { it.uri }, photos.map { it.id })
        assertEquals(listOf(null, null), photos.map { it.takenAtMs })
    }
}
