package com.randompic.media

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a photo the player picked into the copy the game sends (audit S5): re-encoded as a JPEG
 * of at most [PREPARED_MAX_SIDE_PX] on its longest side, the camera's orientation applied to the
 * pixels, and no metadata at all (no GPS, camera model or date). Only the prepared copy ever
 * leaves the phone; PRIVACY.md promises it.
 *
 * Each app implements it over its platform's image codecs. Prepared copies live in the app's
 * private storage and are deleted with the session.
 */
interface MediaPreparer {
    /**
     * Prepares the photo at [sourceUri] and returns the URI of its prepared copy, or null when the
     * photo cannot be read or decoded. Does its work off the caller's thread.
     */
    suspend fun prepare(sourceUri: String): String?

    /** Deletes every prepared copy: they must not outlive the session. */
    fun clear()
}

/** Longest side of a prepared photo, in pixels: sharp on a phone screen, quick over the radio. */
const val PREPARED_MAX_SIDE_PX: Int = 1_600

/** JPEG quality of a prepared photo. */
const val PREPARED_JPEG_QUALITY: Int = 85

/** A size in pixels. */
data class PixelSize(val width: Int, val height: Int)

/**
 * The size a photo of [width] x [height] is prepared at: scaled down, never up, so that its
 * longest side is at most [maxSide], keeping its aspect ratio.
 */
fun preparedSize(width: Int, height: Int, maxSide: Int = PREPARED_MAX_SIDE_PX): PixelSize {
    require(width > 0 && height > 0) { "empty image: ${width}x$height" }
    val longest = max(width, height)
    if (longest <= maxSide) return PixelSize(width, height)
    val scale = maxSide.toDouble() / longest
    return PixelSize(
        width = (width * scale).roundToInt().coerceAtLeast(1),
        height = (height * scale).roundToInt().coerceAtLeast(1)
    )
}
