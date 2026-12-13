package com.randompic.app

import com.randompic.media.AlbumChoice
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory
import platform.Foundation.NSUserDefaults

// The player's photo filters on iOS (decision D1, issue #48): kept in the app's private settings
// under the same names as on Android. They never leave the phone; album names least of all.

private const val KEY_PERIOD = "import_period"
private const val KEY_ALBUM_CHOICE = "import_album_choice"
private const val KEY_CHOSEN_ALBUMS = "import_chosen_albums"
private const val KEY_EXCLUDE_SCREENSHOTS = "import_exclude_screenshots"
private const val KEY_EXCLUDE_SELFIES = "import_exclude_selfies"
private const val KEY_EXCLUDED_CATEGORIES = "import_excluded_categories"

/** The filters kept in [defaults], or the defaults for what was never set or no longer means anything. */
fun storedImportFilters(defaults: NSUserDefaults): ImportFilters {
    val default = ImportFilters()
    return ImportFilters(
        period = ImportPeriod.entries.firstOrNull { it.name == defaults.stringForKey(KEY_PERIOD) } ?: default.period,
        albumChoice = AlbumChoice.entries.firstOrNull { it.name == defaults.stringForKey(KEY_ALBUM_CHOICE) }
            ?: default.albumChoice,
        chosenAlbums = defaults.strings(KEY_CHOSEN_ALBUMS)?.toSet() ?: default.chosenAlbums,
        excludeScreenshots = defaults.boolean(KEY_EXCLUDE_SCREENSHOTS) ?: default.excludeScreenshots,
        excludedCategories = defaults.strings(KEY_EXCLUDED_CATEGORIES)?.map(::PhotoCategory)?.toSet()
            ?: default.excludedCategories,
        excludeSelfies = defaults.boolean(KEY_EXCLUDE_SELFIES) ?: default.excludeSelfies
    )
}

/** Keeps [filters] in [defaults] for the next games. */
fun storeImportFilters(defaults: NSUserDefaults, filters: ImportFilters) {
    defaults.setObject(filters.period.name, KEY_PERIOD)
    defaults.setObject(filters.albumChoice.name, KEY_ALBUM_CHOICE)
    defaults.setObject(filters.chosenAlbums.sorted(), KEY_CHOSEN_ALBUMS)
    defaults.setBool(filters.excludeScreenshots, KEY_EXCLUDE_SCREENSHOTS)
    defaults.setObject(filters.excludedCategories.map { it.name }.sorted(), KEY_EXCLUDED_CATEGORIES)
    defaults.setBool(filters.excludeSelfies, KEY_EXCLUDE_SELFIES)
}

/** [this] with [name] chosen if it was not, and left out if it was. */
fun ImportFilters.togglingAlbum(name: String): ImportFilters =
    copy(chosenAlbums = if (name in chosenAlbums) chosenAlbums - name else chosenAlbums + name)

/** [this] with the given settings changed: Swift sees no default arguments. */
fun ImportFilters.changing(
    period: ImportPeriod? = null,
    albumChoice: AlbumChoice? = null,
    excludeScreenshots: Boolean? = null,
    excludeSelfies: Boolean? = null
): ImportFilters = copy(
    period = period ?: this.period,
    albumChoice = albumChoice ?: this.albumChoice,
    excludeScreenshots = excludeScreenshots ?: this.excludeScreenshots,
    excludeSelfies = excludeSelfies ?: this.excludeSelfies
)

/** [this] with the category named [name] left out if it was kept, and kept if it was left out. */
fun ImportFilters.togglingCategory(name: String): ImportFilters {
    val category = PhotoCategory(name)
    return copy(
        excludedCategories = if (category in excludedCategories) excludedCategories - category else excludedCategories + category
    )
}

/** True when the player leaves out the category named [name]. */
fun ImportFilters.excludesCategory(name: String): Boolean = PhotoCategory(name) in excludedCategories

/** The names of the categories the player leaves out, sorted: what the lobby watches. */
val ImportFilters.excludedCategoryNames: List<String> get() = excludedCategories.map { it.name }.sorted()

/** The names of the categories this phone can find, in the order the filters list them, as on Android. */
val GameUiState.availableCategoryNames: List<String> get() = availableCategories.map { it.name }.sorted()

private fun NSUserDefaults.strings(key: String): List<String>? =
    arrayForKey(key)?.filterIsInstance<String>()

private fun NSUserDefaults.boolean(key: String): Boolean? =
    if (objectForKey(key) == null) null else boolForKey(key)
