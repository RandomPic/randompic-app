package com.randompic.android.media

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** The app as built by default asks for the gallery (decision D1); `-PpickerOnly` removes it. */
@RunWith(AndroidJUnit4::class)
class GalleryPermissionsDeclaredTest {

    @Test
    @Config(sdk = [36])
    fun theDefaultBuildDeclaresTheGalleryOnRecentAndroid() {
        assertTrue(GalleryPermissions.declared(ApplicationProvider.getApplicationContext<Context>()))
    }

    @Test
    @Config(sdk = [28])
    fun theDefaultBuildDeclaresTheGalleryBeforeAndroid13() {
        assertTrue(GalleryPermissions.declared(ApplicationProvider.getApplicationContext<Context>()))
    }
}
