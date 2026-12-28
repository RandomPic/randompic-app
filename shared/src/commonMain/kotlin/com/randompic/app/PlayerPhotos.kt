package com.randompic.app

import com.randompic.media.PhotoInfo

/**
 * What this phone remembers of the player's photos during one session: never sent, and forgotten
 * with the session. It outlives a dropped connection for a short while, so that the player who comes
 * back finds the same photos (issue #236).
 */
internal class PlayerPhotos {
    val picked = PickedPhotos()

    /** Media id -> prepared copy, for the photos offered to the session. */
    val offered = mutableMapOf<String, String>()

    /** The photos the player turned down in the session: no later draw brings them back. */
    val turnedDown = mutableSetOf<String>()

    /** The gallery photos the player confirmed in the session: no later draw takes one of their moments. */
    val confirmedFromGallery = mutableListOf<PhotoInfo>()

    /** The player's own photos shown in the session, by media id (renewal threshold, spec §4). */
    val shown = mutableSetOf<String>()

    /** Shown photos the renewals answered: the next threshold counts the photos shown after them. */
    var renewedFor = 0

    /** The count of shown photos at which the player last declined: asked again once more come up. */
    var renewalDeclinedAt: Int? = null

    /** The photos at [uris] could not be read: they can be drawn or picked again. */
    fun leaveOut(uris: Collection<String>) {
        uris.forEach(picked::forget)
        confirmedFromGallery.removeAll { it.uri in uris }
    }

    /** Leaves out the photos still being prepared when the connection dropped: the host never knew them. */
    fun leaveOutNotOffered() = leaveOut(picked.urisWithout(offered.keys))
}
