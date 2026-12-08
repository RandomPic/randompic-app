package com.randompic.android.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * The runtime permissions Nearby Connections needs, which depend on the Android version.
 *
 * One list for the app's permission prompt and for the instrumented tests: two lists kept in step
 * by hand end up different. Install-time permissions (Wi-Fi state, the Bluetooth pair before
 * Android 12) are only declared, in the manifest.
 */
object NearbyPermissions {

    // The names are string constants copied at build time, and each is only listed from its API level.
    @SuppressLint("InlinedApi")
    fun runtimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = buildList {
        if (sdkInt >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            // Before Android 13, Nearby derives its BLE scan results from location.
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    fun allGranted(context: Context): Boolean = runtimePermissions().all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
}
