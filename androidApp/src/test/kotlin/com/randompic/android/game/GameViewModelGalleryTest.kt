package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.game.GameModePresets
import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoInfo
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.NoConstraint
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Photos drawn from the gallery up to the session's minimum (decision D1, issue #34). */
@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelGalleryTest {

    private val sessions = FakeSessionFactory()
    private val preparer = FakeMediaPreparer()
    private val store = ViewModelStore()
    private lateinit var viewModel: GameViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(), sessions, preparer) } }
        viewModel = ViewModelProvider.create(store, factory)[GameViewModel::class]
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    /** A gallery of [count] photos, `content://g0`, `content://g1`… */
    private class FakeGallery(count: Int, override val access: MediaAccess = MediaAccess.FULL) : MediaSource {
        val photos = List(count) { PhotoInfo(id = "g$it", uri = "content://g$it", takenAtMs = null, modifiedAtMs = 0) }
        override suspend fun listPhotos(): List<PhotoInfo> = photos
    }

    private fun host() = sessions.hosts.single()

    /** Hosts a lobby asking for [minimum] photos each, where this phone already offered [imported]. */
    private fun hostLobby(minimum: Int?, imported: Int = 0) {
        viewModel.hostGame()
        host().state.update { state ->
            val constraint = minimum?.let(::MinimumPhotosConstraint) ?: NoConstraint
            state.copy(
                session = state.session.copy(
                    mode = state.session.mode.copy(importConstraint = constraint),
                    manifestSizes = mapOf("me" to imported)
                )
            )
        }
    }

    private fun offeredUris(): List<String> =
        host().calls.filter { it.startsWith("media") }.flatMap { Regex("prepared://g\\d+").findAll(it).map { m -> m.value }.toList() }

    @Test
    fun theGalleryBringsWhatTheMinimumStillNeeds() {
        hostLobby(minimum = 20, imported = 5)

        viewModel.importFromGallery(FakeGallery(100))

        assertEquals(15, offeredUris().size)
        assertEquals(15, offeredUris().toSet().size, "no photo twice")
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun withoutAMinimumTheGalleryBringsFifty() {
        hostLobby(minimum = null)

        viewModel.importFromGallery(FakeGallery(100))

        assertEquals(50, offeredUris().size)
    }

    @Test
    fun aPhotoAlreadyBroughtIsNotDrawnAgain() {
        hostLobby(minimum = 20)
        val gallery = FakeGallery(25)
        viewModel.importPhotos(gallery.photos.take(10).map { it.uri })

        viewModel.importFromGallery(gallery)

        val offered = offeredUris()
        assertEquals(25, offered.size, "10 picked, then the 15 others")
        assertEquals(25, offered.toSet().size, "none of the picked ones drawn again")
    }

    @Test
    fun aGalleryTooSmallIsReportedAndWhatItHasIsStillBrought() {
        hostLobby(minimum = 20)

        viewModel.importFromGallery(FakeGallery(4, MediaAccess.LIMITED))

        assertEquals(GameError.GalleryShort(found = 4, wanted = 20), viewModel.uiState.value.error)
        assertEquals(4, offeredUris().size)

        viewModel.dismissError()
        assertNull(viewModel.uiState.value.error)
        assertTrue(host().calls.none { it == "dismissError" }, "the session had no error to dismiss")
    }

    @Test
    fun nothingIsDrawnOnceTheMinimumIsReached() {
        hostLobby(minimum = 20, imported = 20)

        viewModel.importFromGallery(FakeGallery(100))

        assertTrue(host().calls.none { it.startsWith("media") })
    }

    @Test
    fun aGuestDrawsFromItsGalleryToo() {
        viewModel.findGames()
        val guest = sessions.guests.last()
        val lobby = Session(
            id = "s",
            hostId = "alice",
            mode = GameModePresets.Competitive.copy(importConstraint = MinimumPhotosConstraint(20)),
            players = emptyList(),
            state = SessionState.LOBBY
        )
        guest.state.update { it.copy(phase = ClientPhase.JOINED, session = lobby) }

        viewModel.importFromGallery(FakeGallery(30))

        val offered = guest.calls.single { it.startsWith("media") }
        assertEquals(20, Regex("prepared://g\\d+").findAll(offered).count())
    }
}
