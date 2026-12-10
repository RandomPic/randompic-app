package com.randompic.android.game

import android.content.Context
import com.randompic.media.AlbumChoice
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory
import com.randompic.model.sanitizeDisplayName
import java.util.UUID

/**
 * This phone's player: a stable id, generated once, and the name the player types. The name is
 * empty until the player chooses one: the phone's model is never used, since it is shown to every
 * phone nearby (audit S9).
 */
interface LocalPlayerStore {
    val playerId: String
    var displayName: String

    /** The free filters of the gallery import (issue #35), kept between games. Never leave the phone. */
    var importFilters: ImportFilters
}

/**
 * Keeps the player in the app's private preferences, as the prototype did. The id is the only
 * identifier that travels on the wire, so it must not change between sessions.
 */
class SharedPrefsLocalPlayerStore(context: Context) : LocalPlayerStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override val playerId: String = prefs.getString(KEY_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_ID, it).apply() }

    override var displayName: String
        get() = prefs.getString(KEY_NAME, null).orEmpty()
        set(value) {
            // A name with nothing to show is ignored: the previous one stays.
            sanitizeDisplayName(value)?.let { prefs.edit().putString(KEY_NAME, it).apply() }
        }

    override var importFilters: ImportFilters
        get() {
            val default = ImportFilters()
            return ImportFilters(
                period = enumOr(prefs.getString(KEY_PERIOD, null), default.period),
                albumChoice = enumOr(prefs.getString(KEY_ALBUM_CHOICE, null), default.albumChoice),
                chosenAlbums = prefs.getStringSet(KEY_CHOSEN_ALBUMS, null)?.toSet() ?: default.chosenAlbums,
                excludeScreenshots = prefs.getBoolean(KEY_EXCLUDE_SCREENSHOTS, default.excludeScreenshots),
                excludedCategories = prefs.getStringSet(KEY_EXCLUDED_CATEGORIES, null)?.map(::PhotoCategory)?.toSet()
                    ?: default.excludedCategories
            )
        }
        set(value) {
            prefs.edit()
                .putString(KEY_PERIOD, value.period.name)
                .putString(KEY_ALBUM_CHOICE, value.albumChoice.name)
                .putStringSet(KEY_CHOSEN_ALBUMS, value.chosenAlbums)
                .putBoolean(KEY_EXCLUDE_SCREENSHOTS, value.excludeScreenshots)
                .putStringSet(KEY_EXCLUDED_CATEGORIES, value.excludedCategories.map { it.name }.toSet())
                .apply()
        }

    private companion object {
        const val PREFS = "random_pic_player"
        const val KEY_ID = "player_id"
        const val KEY_NAME = "display_name"
        const val KEY_PERIOD = "import_period"
        const val KEY_ALBUM_CHOICE = "import_album_choice"
        const val KEY_CHOSEN_ALBUMS = "import_chosen_albums"
        const val KEY_EXCLUDE_SCREENSHOTS = "import_exclude_screenshots"
        const val KEY_EXCLUDED_CATEGORIES = "import_excluded_categories"

        /** A value written by another version of the app falls back to the default. */
        inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}
