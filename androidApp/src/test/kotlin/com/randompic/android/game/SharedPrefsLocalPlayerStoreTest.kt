package com.randompic.android.game

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
}
