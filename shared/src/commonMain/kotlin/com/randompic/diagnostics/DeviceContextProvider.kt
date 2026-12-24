package com.randompic.diagnostics

/**
 * Supplies the platform-specific context blocks.
 *
 * An interface so that report assembly stays testable without a device. Each app implements it.
 */
interface DeviceContextProvider {
    fun appContext(): AppContext
    fun deviceContext(): DeviceContext

    /** What the player allows the app to use now, from what the system says without asking them. */
    fun permissions(): List<PermissionState>
}
