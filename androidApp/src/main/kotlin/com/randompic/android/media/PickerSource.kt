package com.randompic.android.media

import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoInfo

/**
 * The fallback of decision D1: the photos the player picked in the system photo picker, when the
 * app has no gallery access (refused, or a build shipped without the permission). The picker
 * gives URIs only: no date, folder or screenshot mark, so only the classifier filters them.
 */
class PickerSource(private val uris: List<String>) : MediaSource {
    override val access = MediaAccess.PICKER

    override suspend fun listPhotos(): List<PhotoInfo> =
        uris.distinct().map { PhotoInfo(id = it, uri = it, takenAtMs = null, modifiedAtMs = 0) }
}
