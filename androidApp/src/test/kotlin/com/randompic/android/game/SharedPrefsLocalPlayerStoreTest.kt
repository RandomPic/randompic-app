package com.randompic.android.game

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.media.AlbumChoice
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** The stored player on the JVM (Robolectric): no name until the player types one (audit S9). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SharedPrefsLocalPlayerStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theFirstLaunchHasNoNameAndNeverThePhonesModel() {
        val store = SharedPrefsLocalPlayerStore(context)

        assertEquals("", store.displayName)
        assertNotEquals(Build.MODEL, store.displayName)
    }

    @Test
    fun theNameIsCleanedKeptAndABlankOneIgnored() {
        val store = SharedPrefsLocalPlayerStore(context)

        store.displayName = "  Alice\u0000  "
        store.displayName = " ​ "

        assertEquals("Alice", store.displayName)
        assertEquals("Alice", SharedPrefsLocalPlayerStore(context).displayName, "kept between launches")
    }

    @Test
    fun theIdStaysTheSameBetweenLaunches() {
        assertEquals(SharedPrefsLocalPlayerStore(context).playerId, SharedPrefsLocalPlayerStore(context).playerId)
    }

    @Test
    fun theImportFiltersStartAtTheirDefaultsAndAreKeptBetweenLaunches() {
        assertEquals(ImportFilters(), SharedPrefsLocalPlayerStore(context).importFilters)
        val chosen = ImportFilters(
            period = ImportPeriod.LAST_3_YEARS,
            albumChoice = AlbumChoice.EXCEPT,
            chosenAlbums = setOf("Moi", "WhatsApp Images"),
            excludeScreenshots = false,
            excludedCategories = setOf(PhotoCategory.SCREEN)
        )

        SharedPrefsLocalPlayerStore(context).importFilters = chosen

        assertEquals(chosen, SharedPrefsLocalPlayerStore(context).importFilters)
    }

    @Test
    fun anUnknownStoredChoiceFallsBackToTheDefault() {
        context.getSharedPreferences("random_pic_player", Context.MODE_PRIVATE).edit()
            .putString("import_period", "LAST_CENTURY")
            .putString("import_album_choice", "SOME")
            .commit()

        val filters = SharedPrefsLocalPlayerStore(context).importFilters

        assertEquals(ImportPeriod.ANY_TIME, filters.period)
        assertEquals(AlbumChoice.ALL, filters.albumChoice)
    }

    @Test
    fun keepingEveryCategoryIsKeptToo() {
        SharedPrefsLocalPlayerStore(context).importFilters = ImportFilters(excludedCategories = emptySet())

        assertEquals(emptySet(), SharedPrefsLocalPlayerStore(context).importFilters.excludedCategories)
    }
}
