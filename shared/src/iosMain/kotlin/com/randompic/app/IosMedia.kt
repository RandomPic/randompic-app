package com.randompic.app

import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoInfo
import com.randompic.media.PREPARED_JPEG_QUALITY
import com.randompic.media.PREPARED_MAX_SIDE_PX
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

// What the iOS app needs to import photos with the shared controller (issue #48, decision D1).

/**
 * The player's photo library as the app sees it. Swift cannot implement a Kotlin `suspend`
 * function, so the app implements this callback version of [MediaSource]: call [onListed] once,
 * from any thread.
 */
interface SwiftMediaSource {
    val access: MediaAccess

    fun listPhotos(onListed: (List<PhotoInfo>) -> Unit)
}

private class CallbackMediaSource(private val swift: SwiftMediaSource) : MediaSource {
    override val access: MediaAccess get() = swift.access

    override suspend fun listPhotos(): List<PhotoInfo> = suspendCancellableCoroutine { call ->
        swift.listPhotos { photos -> if (call.isActive) call.resume(photos) }
    }
}

/** The [MediaSource] the controller's import and analysis read, over the app's [SwiftMediaSource]. */
fun iosMediaSource(swift: SwiftMediaSource): MediaSource = CallbackMediaSource(swift)

/** Longest side of a prepared photo, in pixels (audit S5), as on Android. */
val PREPARED_PHOTO_MAX_SIDE: Int get() = PREPARED_MAX_SIDE_PX

/** JPEG quality of a prepared photo, from 0 to 1, as on Android. */
val PREPARED_PHOTO_QUALITY: Double get() = PREPARED_JPEG_QUALITY / 100.0
