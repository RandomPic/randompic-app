package com.randompic.diagnostics

import kotlinx.serialization.Serializable

@Serializable
enum class ReportCategory { HOSTING, JOINING, IMPORTING, VOTING, REVEAL, OTHER }

/** App build metadata. Contains no user or device-identifying data. */
@Serializable
data class AppContext(
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val gitSha: String
)

@Serializable
enum class Platform { ANDROID, IOS }

/**
 * OS and hardware metadata, on both platforms (decision D4).
 *
 * String fields here hold OS-supplied values such as the device model. They must never hold user
 * data. Unlike [DiagnosticEvent] this is a fixed, reviewed field set that does not grow over time,
 * which is why the type allow-list does not apply to it.
 */
@Serializable
data class DeviceContext(
    val platform: Platform,
    /** What the player reads in the phone's settings: "15", "18.2". */
    val osVersion: String,
    val manufacturer: String,
    /** The model ("Pixel 8", "iPhone17,1"), never the name the player gave the phone. */
    val model: String,
    /** Language and country only. */
    val locale: String,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
    val freeStorageMb: Long,
    /** Android only; absent from an iPhone's report. */
    val apiLevel: Int? = null,
    /** Android only; absent from an iPhone's report. */
    val playServicesAvailable: Boolean? = null
)

/** Shape of the session at report time. Never its id, name or player names. */
@Serializable
data class SessionContext(
    val role: Role,
    val playerCount: Int,
    val mode: ModeKind,
    val roundNumber: Int,
    val state: SessionStateKind,
    val poolSize: Int
)

@Serializable
data class PermissionState(val kind: PermissionKind, val granted: Boolean)

/**
 * Exception class and stack frames only.
 *
 * The exception *message* is deliberately absent: messages routinely embed a file path, for
 * example "FileNotFoundException: /storage/emulated/0/DCIM/Screenshots/Screenshot_2026-03-14.png".
 */
@Serializable
data class CrashInfo(val exceptionClass: String, val frames: List<String>)

@Serializable
data class BugReport(
    val schemaVersion: Int = SCHEMA_VERSION,
    val category: ReportCategory,
    /** The only free-form field in the payload. The player writes it and sees it again before sending. */
    val userDescription: String,
    val app: AppContext,
    val device: DeviceContext,
    val session: SessionContext? = null,
    val permissions: List<PermissionState> = emptyList(),
    val events: List<DiagnosticEvent> = emptyList(),
    val crash: CrashInfo? = null
) {
    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_BYTES = 65_536
    }
}
