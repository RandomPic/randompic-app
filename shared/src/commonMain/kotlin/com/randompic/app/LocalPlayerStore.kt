package com.randompic.app

import com.randompic.media.ImportFilters

/**
 * This phone's player: a stable id, generated once, and the name the player types. The name is
 * empty until the player chooses one: the phone's model is never used, since it is shown to every
 * phone nearby (audit S9). Each app keeps it in its private settings.
 */
interface LocalPlayerStore {
    val playerId: String

    /** Set by [GameController.setDisplayName] once cleaned by `sanitizeDisplayName`. */
    var displayName: String

    /** The free filters of the gallery import (issue #35), kept between games. Never leave the phone. */
    var importFilters: ImportFilters
}
