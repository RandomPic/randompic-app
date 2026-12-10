package com.randompic.android.game

import java.util.UUID

/**
 * Gives a media id to each photo the player picked with the system picker, the provisional import
 * of M0 (decision D1 brings the real import in M1). Ids are random, as in the prototype, so they
 * say nothing about the photo. Picking the same photo again keeps its id, so it is offered once.
 */
class PickedPhotos(private val newId: () -> String = { UUID.randomUUID().toString() }) {

    private val idsByUri = mutableMapOf<String, String>()

    /** True if the photo at [uri] was picked before. */
    operator fun contains(uri: String): Boolean = uri in idsByUri

    /** Returns media id -> URI for the photos of [uris] not picked before. */
    fun add(uris: List<String>): Map<String, String> =
        uris.distinct()
            .filterNot { it in idsByUri }
            .associateBy { uri -> newId().also { idsByUri[uri] = it } }
}
