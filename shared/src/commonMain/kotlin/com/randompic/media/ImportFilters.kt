package com.randompic.media

/** How far back the photos may go, counted from the moment of the import. */
enum class ImportPeriod(val days: Int?) {
    ANY_TIME(null),
    LAST_MONTH(30),
    LAST_YEAR(365),
    LAST_3_YEARS(3 * 365 + 1)
}

/** Which albums (folders on Android) the photos may come from. */
enum class AlbumChoice {
    /** Every album: the chosen ones are ignored. */
    ALL,

    /** Only the chosen albums. */
    ONLY,

    /** Every album but the chosen ones. */
    EXCEPT
}

/**
 * The free filters a player sets before the game (decision D1, issue #35). They stay on the phone:
 * album names are private, so [toString] never prints them, and nothing here goes in a message or
 * a diagnostic.
 */
data class ImportFilters(
    val period: ImportPeriod = ImportPeriod.ANY_TIME,
    val albumChoice: AlbumChoice = AlbumChoice.ALL,
    val chosenAlbums: Set<String> = emptySet(),
    val excludeScreenshots: Boolean = true,
    /** Left out when the phone's classifier finds them (issue #36): documents and screens by default. */
    val excludedCategories: Set<PhotoCategory> = setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN),
    /**
     * Leaves out the photos taken with the front camera, where the platform tells (the iOS
     * *Selfies* album, decision D1). Off by default: the player chooses it.
     */
    val excludeSelfies: Boolean = false
) {
    /** The filter chain these settings stand for, with the period counted back from [nowMs]. */
    fun chain(nowMs: Long): List<MediaFilter> = buildList {
        period.days?.let { add(PeriodFilter(fromMs = nowMs - it * DAY_MS)) }
        when (albumChoice) {
            AlbumChoice.ALL -> Unit
            AlbumChoice.ONLY -> add(IncludedAlbumsFilter(chosenAlbums))
            AlbumChoice.EXCEPT -> if (chosenAlbums.isNotEmpty()) add(ExcludedAlbumsFilter(chosenAlbums))
        }
        if (excludeScreenshots) add(ScreenshotFilter)
        if (excludeSelfies) add(SelfieFilter)
        if (excludedCategories.isNotEmpty()) add(ExcludedCategoriesFilter(excludedCategories))
    }

    override fun toString(): String =
        "ImportFilters(period=$period, albumChoice=$albumChoice, chosenAlbums=${chosenAlbums.size}, " +
            "excludeScreenshots=$excludeScreenshots, excludedCategories=${excludedCategories.map { it.name }}, " +
            "excludeSelfies=$excludeSelfies)"

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1_000
    }
}

/** One album of the gallery, as the filter settings list it. */
data class AlbumSummary(val name: String, val photoCount: Int)

/** The albums of [photos], largest first; photos without an album are not listed. */
fun albumsOf(photos: List<PhotoInfo>): List<AlbumSummary> =
    photos.mapNotNull { it.album }
        .groupingBy { it }
        .eachCount()
        .map { (name, count) -> AlbumSummary(name, count) }
        .sortedWith(compareByDescending<AlbumSummary> { it.photoCount }.thenBy { it.name })
