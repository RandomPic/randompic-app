package com.randompic.diagnostics

/** An Android phone and an iPhone, for the report tests. */
internal val samplePixel = DeviceContext(
    platform = Platform.ANDROID,
    osVersion = "15",
    manufacturer = "Google",
    model = "Pixel 8",
    locale = "fr-FR",
    screenWidthDp = 411,
    screenHeightDp = 914,
    freeStorageMb = 12_000,
    apiLevel = 35,
    playServicesAvailable = true
)

internal val sampleIphone = DeviceContext(
    platform = Platform.IOS,
    osVersion = "18.2",
    manufacturer = "Apple",
    model = "iPhone17,1",
    locale = "fr-FR",
    screenWidthDp = 402,
    screenHeightDp = 874,
    freeStorageMb = 40_000
)

internal class FakeDevice(
    private val device: DeviceContext = samplePixel,
    private val permissions: List<PermissionState> = listOf(PermissionState(PermissionKind.BLUETOOTH_SCAN, granted = true))
) : DeviceContextProvider {
    override fun appContext() = AppContext("1.0", 1, "release", "abc1234")
    override fun deviceContext() = device
    override fun permissions() = permissions
}
