package com.randompic.android.media

import android.Manifest
import com.randompic.media.MediaAccess
import org.junit.Test
import kotlin.test.assertEquals

class GalleryPermissionsTest {

    @Test
    fun eachAndroidVersionAsksForItsOwnPermissions() {
        assertEquals(listOf(Manifest.permission.READ_EXTERNAL_STORAGE), GalleryPermissions.toRequest(26))
        assertEquals(listOf(Manifest.permission.READ_EXTERNAL_STORAGE), GalleryPermissions.toRequest(32))
        assertEquals(listOf(Manifest.permission.READ_MEDIA_IMAGES), GalleryPermissions.toRequest(33))
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            GalleryPermissions.toRequest(34)
        )
    }

    @Test
    fun allPhotosSharedIsFullAccess() {
        assertEquals(MediaAccess.FULL, access(36, Manifest.permission.READ_MEDIA_IMAGES))
        assertEquals(MediaAccess.FULL, access(33, Manifest.permission.READ_MEDIA_IMAGES))
        assertEquals(MediaAccess.FULL, access(26, Manifest.permission.READ_EXTERNAL_STORAGE))
    }

    @Test
    fun somePhotosSharedIsLimitedAccessFromAndroid14() {
        assertEquals(MediaAccess.LIMITED, access(34, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        assertEquals(MediaAccess.LIMITED, access(36, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    }

    @Test
    fun refusedOrIrrelevantPermissionsFallBackToThePicker() {
        assertEquals(MediaAccess.PICKER, access(36))
        assertEquals(MediaAccess.PICKER, access(26))
        // An old permission means nothing on a new Android, and the other way round.
        assertEquals(MediaAccess.PICKER, access(33, Manifest.permission.READ_EXTERNAL_STORAGE))
        assertEquals(MediaAccess.PICKER, access(32, Manifest.permission.READ_MEDIA_IMAGES))
        assertEquals(MediaAccess.PICKER, access(33, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
    }

    private fun access(sdk: Int, vararg granted: String) =
        GalleryPermissions.access(sdk) { it in granted }
}
