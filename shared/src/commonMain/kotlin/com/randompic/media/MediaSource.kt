package com.randompic.media

/**
 * A photo of the player's gallery as a [MediaSource] lists it: what the free filters read, and no
 * pixel. Nothing here ever leaves the device (decision D1, bug-reporting §3).
 */
data class PhotoInfo(
    /** Stable on this device: the MediaStore id on Android, the asset's local identifier on iOS. */
    val id: String,
    /** Where the platform reads the photo, to prepare it ([MediaPreparer]) or classify it. */
    val uri: String,
    /** When it was taken, or null when the platform does not know. */
    val takenAtMs: Long?,
    /** Last change of the file: an analysis made before it is stale ([AnalysisCache]). */
    val modifiedAtMs: Long,
    /** The album, or the folder on Android; null when there is none. */
    val album: String? = null,
    /** True when the platform marks it as a screenshot (Screenshots folder, iOS smart album). */
    val isScreenshot: Boolean = false,
    /** True when the platform marks it as taken with the front camera (iOS Selfies album). */
    val isSelfie: Boolean = false
)

/** How much of the gallery the player let the app see (decision D1). */
enum class MediaAccess {
    /** The whole gallery. */
    FULL,

    /** Only the photos the player shared with the app (Android 14+, iOS). */
    LIMITED,

    /** No gallery access: only the photos picked in the system picker. */
    PICKER
}

/**
 * Where the player's photos come from. The gallery, whether fully or partly shared, and the
 * system picker used as a fallback all sit behind this interface, so the rest of the import never
 * depends on which one the player ended up with.
 */
interface MediaSource {
    val access: MediaAccess

    /** Every photo this source can see, without pixels. Does its work off the caller's thread. */
    suspend fun listPhotos(): List<PhotoInfo>
}
