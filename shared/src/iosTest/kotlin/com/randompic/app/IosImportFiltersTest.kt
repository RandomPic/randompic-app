package com.randompic.app

import com.randompic.media.AlbumChoice
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The player's photo filters kept in the iOS settings between games (issue #48). */
class IosImportFiltersTest {

    private val suite = "IosImportFiltersTest-${NSUUID().UUIDString}"
    private val defaults = NSUserDefaults(suiteName = suite)

    @AfterTest
    fun forget() {
        defaults.removePersistentDomainForName(suite)
    }

    @Test
    fun aNewPlayerHasTheDefaultFilters() {
        assertEquals(ImportFilters(), storedImportFilters(defaults))
    }

    @Test
    fun everySettingIsKept() {
        val filters = ImportFilters(
            period = ImportPeriod.LAST_YEAR,
            albumChoice = AlbumChoice.EXCEPT,
            chosenAlbums = setOf("Me", "Work"),
            excludeScreenshots = false,
            excludedCategories = setOf(PhotoCategory.DOCUMENT),
            excludeSelfies = true
        )

        storeImportFilters(defaults, filters)

        assertEquals(filters, storedImportFilters(NSUserDefaults(suiteName = suite)))
    }

    @Test
    fun aSettingFromAnotherVersionFallsBackToTheDefault() {
        defaults.setObject("LAST_DECADE", "import_period")

        assertEquals(ImportPeriod.ANY_TIME, storedImportFilters(defaults).period)
    }

    @Test
    fun swiftChangesOneSettingAtATime() {
        val filters = ImportFilters().changing(period = ImportPeriod.LAST_MONTH, excludeSelfies = true).togglingAlbum("Me")

        assertEquals(ImportPeriod.LAST_MONTH, filters.period)
        assertEquals(true, filters.excludeSelfies)
        assertEquals(true, filters.excludeScreenshots, "the others stay")
        assertEquals(setOf("Me"), filters.chosenAlbums)
        assertEquals(emptySet(), filters.togglingAlbum("Me").chosenAlbums)
    }

    @Test
    fun swiftLeavesOutACategoryByItsName() {
        // Documents and screens are left out by default.
        val filters = ImportFilters().togglingCategory("screen")

        assertEquals(setOf(PhotoCategory.DOCUMENT), filters.excludedCategories)
        assertEquals(true, filters.excludesCategory("document"))
        assertEquals(false, filters.excludesCategory("screen"))
        assertEquals(setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN), filters.togglingCategory("screen").excludedCategories)
    }

    @Test
    fun theCategoriesAreListedAsOnAndroid() {
        val state = GameUiState(
            localPlayerId = "me",
            displayName = "Me",
            availableCategories = setOf(PhotoCategory.SCREEN, PhotoCategory.DOCUMENT)
        )

        assertEquals(listOf("document", "screen"), state.availableCategoryNames)
    }
}
