package com.randompic.android.report

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.diagnostics.PermissionKind
import com.randompic.diagnostics.PermissionState
import com.randompic.diagnostics.Platform
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a report says of an Android phone (bug-reporting.md §6). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "fr-rFR-w411dp-h914dp")
class AndroidDeviceContextTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val provider = AndroidDeviceContextProvider(app)

    @Test
    fun thePhoneIsDescribedByItsModelAndItsVersion() {
        ShadowBuild.setManufacturer("Google")
        ShadowBuild.setModel("Pixel 8")

        val device = provider.deviceContext()

        assertEquals(Platform.ANDROID, device.platform)
        assertEquals("Google", device.manufacturer)
        assertEquals("Pixel 8", device.model)
        assertEquals(36, device.apiLevel)
        assertEquals(Build.VERSION.RELEASE, device.osVersion)
        assertEquals(411, device.screenWidthDp)
        assertEquals(914, device.screenHeightDp)
        assertEquals("fr-FR", device.locale)
        assertTrue(device.freeStorageMb >= 0)
    }

    @Test
    fun theLocaleIsALanguageAndACountryOnly() {
        // Android 14 and later add the player's regional preferences to the locale.
        app.resources.configuration.setLocale(Locale.forLanguageTag("fr-FR-u-fw-mon-mu-celsius"))
        assertEquals("fr-FR", provider.deviceContext().locale)
    }

    @Test
    fun theAppIsDescribedByItsBuild() {
        val build = provider.appContext()
        assertEquals("0.1.0", build.versionName)
        assertEquals(1, build.versionCode)
        assertEquals("debug", build.buildType)
        assertEquals("unknown", build.gitSha)
    }

    @Test
    fun eachPermissionOfThisAndroidVersionSaysWhetherItIsGranted() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

        assertEquals(
            setOf(
                PermissionState(PermissionKind.BLUETOOTH_ADVERTISE, granted = false),
                PermissionState(PermissionKind.BLUETOOTH_CONNECT, granted = false),
                PermissionState(PermissionKind.BLUETOOTH_SCAN, granted = true),
                PermissionState(PermissionKind.NEARBY_WIFI_DEVICES, granted = false),
                PermissionState(PermissionKind.PHOTO_LIBRARY, granted = false),
                PermissionState(PermissionKind.PHOTO_LIBRARY_PARTIAL, granted = true)
            ),
            provider.permissions().toSet()
        )
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid12TheRadioNeedsTheLocation() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_EXTERNAL_STORAGE)

        assertEquals(
            setOf(
                PermissionState(PermissionKind.FINE_LOCATION, granted = true),
                PermissionState(PermissionKind.PHOTO_LIBRARY, granted = true)
            ),
            provider.permissions().toSet()
        )
    }
}
