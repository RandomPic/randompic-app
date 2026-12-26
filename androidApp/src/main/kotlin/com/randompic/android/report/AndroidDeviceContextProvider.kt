package com.randompic.android.report

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.randompic.android.BuildConfig
import com.randompic.android.media.GalleryPermissions
import com.randompic.android.transport.NearbyPermissions
import com.randompic.diagnostics.AppContext
import com.randompic.diagnostics.DeviceContext
import com.randompic.diagnostics.DeviceContextProvider
import com.randompic.diagnostics.PermissionKind
import com.randompic.diagnostics.PermissionState
import com.randompic.diagnostics.Platform

/** What a report says of this phone (bug-reporting.md §6): its model, never its name or its ids. */
class AndroidDeviceContextProvider(context: Context) : DeviceContextProvider {

    private val context = context.applicationContext

    override fun appContext() = AppContext(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        buildType = BuildConfig.BUILD_TYPE,
        gitSha = BuildConfig.GIT_SHA
    )

    override fun deviceContext(): DeviceContext {
        val screen = context.resources.configuration
        val locale = screen.locales[0]
        return DeviceContext(
            platform = Platform.ANDROID,
            osVersion = Build.VERSION.RELEASE,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            // Not toLanguageTag(): it would add the player's regional preferences.
            locale = listOf(locale.language, locale.country).filter(String::isNotEmpty).joinToString("-"),
            screenWidthDp = screen.screenWidthDp,
            screenHeightDp = screen.screenHeightDp,
            freeStorageMb = StatFs(context.filesDir.path).availableBytes / (1024 * 1024),
            apiLevel = Build.VERSION.SDK_INT,
            playServicesAvailable =
                GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        )
    }

    override fun permissions(): List<PermissionState> =
        (NearbyPermissions.runtimePermissions() + GalleryPermissions.toRequest()).mapNotNull { name ->
            kinds[name]?.let { PermissionState(it, context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) }
        }

    private companion object {
        // The names are string constants copied at build time, and each is only looked up from its API level.
        @SuppressLint("InlinedApi")
        val kinds = mapOf(
            Manifest.permission.BLUETOOTH_ADVERTISE to PermissionKind.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT to PermissionKind.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN to PermissionKind.BLUETOOTH_SCAN,
            Manifest.permission.NEARBY_WIFI_DEVICES to PermissionKind.NEARBY_WIFI_DEVICES,
            // Asked for together with the coarse one, which adds nothing to the report.
            Manifest.permission.ACCESS_FINE_LOCATION to PermissionKind.FINE_LOCATION,
            Manifest.permission.READ_EXTERNAL_STORAGE to PermissionKind.PHOTO_LIBRARY,
            Manifest.permission.READ_MEDIA_IMAGES to PermissionKind.PHOTO_LIBRARY,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED to PermissionKind.PHOTO_LIBRARY_PARTIAL
        )
    }
}
