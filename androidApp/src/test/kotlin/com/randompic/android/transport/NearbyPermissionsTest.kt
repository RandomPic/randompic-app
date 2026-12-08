package com.randompic.android.transport

import org.junit.Test
import kotlin.test.assertEquals

class NearbyPermissionsTest {

    @Test
    fun beforeAndroid12OnlyLocationIsAsked() {
        assertEquals(
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
            NearbyPermissions.runtimePermissions(sdkInt = 26)
        )
    }

    @Test
    fun android12AsksForBluetoothAndStillLocation() {
        assertEquals(
            listOf(
                "android.permission.BLUETOOTH_ADVERTISE",
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION"
            ),
            NearbyPermissions.runtimePermissions(sdkInt = 31)
        )
    }

    @Test
    fun fromAndroid13NearbyWifiReplacesLocation() {
        assertEquals(
            listOf(
                "android.permission.BLUETOOTH_ADVERTISE",
                "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN",
                "android.permission.NEARBY_WIFI_DEVICES"
            ),
            NearbyPermissions.runtimePermissions(sdkInt = 36)
        )
    }
}
