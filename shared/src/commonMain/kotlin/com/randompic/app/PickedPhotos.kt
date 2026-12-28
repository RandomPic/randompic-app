package com.randompic.app

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Gives a media id to each photo the player picked with the system picker, the provisional import
 * of M0 (decision D1 brings the real import in M1). Ids are random, as in the prototype, so they
 * say nothing about the photo. Picking the same photo again keeps its id, so it is offered once.
 */
@OptIn(ExperimentalUuidApi::class)
class PickedPhotos(private val newId: () -> String = { Uuid.random().toString() }) {

    private val idsByUri = mutableMapOf<String, String>()

    /** True if the photo at [uri] was picked before. */
    operator fun contains(uri: String): Boolean = uri in idsByUri

    /** Forgets the photo at [uri], which could not be prepared: it can be drawn or picked again. */
    fun forget(uri: String) {
        idsByUri -= uri
    }

    /** The URIs of the photos whose media id is not one of [mediaIds]. */
    fun urisWithout(mediaIds: Set<String>): List<String> = idsByUri.filterValues { it !in mediaIds }.keys.toList()

    /** Returns media id -> URI for the photos of [uris] not picked before. */
    fun add(uris: List<String>): Map<String, String> =
        uris.distinct()
            .filterNot { it in idsByUri }
            .associateBy { uri -> newId().also { idsByUri[uri] = it } }
}
