package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import com.randompic.android.media.AndroidMediaPreparer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals

/**
 * Audit S6: the copies of the player's photos, and the photos received from others, never outlive
 * the session: deleted when it ends, when the screens close, and at the next start after the
 * process was killed. Runs on Robolectric for a real app cache directory.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LeftoverMediaTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prepared = File(context.cacheDir, "prepared_media")
    private val received = File(context.cacheDir, "received_media")
    private val store = ViewModelStore()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun newViewModel(): GameViewModel {
        val factory = viewModelFactory {
            initializer { GameViewModel(InMemoryPlayerStore(), FakeSessionFactory(), AndroidMediaPreparer(context)) }
        }
        return ViewModelProvider.create(store, factory)[GameViewModel::class]
    }

    private fun File.leaveCopies(vararg names: String) {
        mkdirs()
        names.forEach { File(this, it).writeBytes(byteArrayOf(1, 2, 3)) }
    }

    private fun File.fileCount() = listFiles()?.size ?: 0

    @Test
    fun copiesLeftByAKilledProcessAreDeletedAtTheNextStart() {
        prepared.leaveCopies("a.jpg", "b.jpg")

        newViewModel()

        assertEquals(0, prepared.fileCount())
    }

    @Test
    fun copiesAreDeletedWhenTheSessionEnds() {
        val viewModel = newViewModel()
        viewModel.hostGame()
        prepared.leaveCopies("a.jpg")

        viewModel.leaveSession()

        assertEquals(0, prepared.fileCount())
    }

    @Test
    fun copiesAreDeletedWhenTheScreensClose() {
        newViewModel().hostGame()
        prepared.leaveCopies("a.jpg")

        store.clear()

        assertEquals(0, prepared.fileCount())
    }

    @Test
    fun receivedPhotosLeftByAKilledProcessAreDeletedAtTheNextStart() {
        received.leaveCopies("media-m1.bin", "pending-7.bin")

        NearbySessionFactory(context).release()

        assertEquals(0, received.fileCount())
    }
}
