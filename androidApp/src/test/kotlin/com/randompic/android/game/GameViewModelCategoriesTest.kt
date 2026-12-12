package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.app.GameError
import com.randompic.media.ImportFilters
import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.model.MinimumPhotosConstraint
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Photos the phone's classifier puts in a category the player left out (issue #36). */
@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelCategoriesTest {

    private val sessions = FakeSessionFactory()
    private val store = ViewModelStore()
    private val player = InMemoryPlayerStore()

    /** Every third photo is a document, every fifth a screen; it counts what it looked at. */
    private val classifier = object : PhotoClassifier {
        val classified = mutableListOf<String>()
        override val categories = setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN)
        override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
            classified += photo.id
            val n = photo.id.removePrefix("g").toInt()
            return PhotoAnalysis(setOfNotNull(PhotoCategory.DOCUMENT.takeIf { n % 3 == 0 }, PhotoCategory.SCREEN.takeIf { n % 5 == 0 }))
        }
    }

    private val gallery = object : MediaSource {
        override val access = MediaAccess.FULL
        override suspend fun listPhotos() = List(100) { PhotoInfo(id = "g$it", uri = "content://g$it", takenAtMs = null, modifiedAtMs = 0) }
    }

    private lateinit var viewModel: GameViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val factory = viewModelFactory { initializer { GameViewModel(player, sessions, FakeMediaPreparer(), classifier = classifier) } }
        viewModel = ViewModelProvider.create(store, factory)[GameViewModel::class]
        viewModel.hostGame()
        sessions.hosts.single().state.update { state ->
            state.copy(session = state.session.copy(mode = state.session.mode.copy(importConstraint = MinimumPhotosConstraint(20))))
        }
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun drawn(): List<Int> = sessions.hosts.single().calls.filter { it.startsWith("media") }
        .flatMap { Regex("prepared://g(\\d+)").findAll(it).map { m -> m.groupValues[1].toInt() }.toList() }

    @Test
    fun documentsAndScreensAreLeftOutByDefault() {
        viewModel.importFromGallery(gallery)

        assertEquals(20, drawn().size)
        assertTrue(drawn().none { it % 3 == 0 || it % 5 == 0 }, "no document or screen: ${drawn()}")
    }

    @Test
    fun aCategoryThePlayerKeepsIsDrawnAgain() {
        viewModel.changeImportFilters(ImportFilters(excludedCategories = setOf(PhotoCategory.SCREEN)))

        viewModel.importFromGallery(gallery)

        assertTrue(drawn().none { it % 5 == 0 }, "no screen: ${drawn()}")
        assertEquals(20, drawn().size)
    }

    @Test
    fun withNothingLeftOutTheClassifierIsNotAsked() {
        viewModel.changeImportFilters(ImportFilters(excludedCategories = emptySet()))

        viewModel.importFromGallery(gallery)

        assertEquals(20, drawn().size)
        assertEquals(emptyList(), classifier.classified)
    }

    @Test
    fun theSettingsOfferWhatTheClassifierCanFind() {
        assertEquals(setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN), viewModel.uiState.value.availableCategories)
    }

    @Test
    fun aClassifierThatFailsKeepsEveryPhotoAndSaysSoOnce() {
        val store = ViewModelStore()
        val sessions = FakeSessionFactory()
        val broken = object : PhotoClassifier {
            var calls = 0
            override val categories = setOf(PhotoCategory.DOCUMENT)
            override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
                calls++
                error("no model")
            }
        }
        val factory = viewModelFactory { initializer { GameViewModel(InMemoryPlayerStore(), sessions, FakeMediaPreparer(), classifier = broken) } }
        val failing = ViewModelProvider.create(store, factory)[GameViewModel::class]
        failing.hostGame()
        sessions.hosts.single().state.update { state ->
            state.copy(session = state.session.copy(mode = state.session.mode.copy(importConstraint = MinimumPhotosConstraint(20))))
        }

        failing.importFromGallery(gallery)

        val drawn = sessions.hosts.single().calls.filter { it.startsWith("media") }.flatMap { Regex("prepared://g\\d+").findAll(it).toList() }
        assertEquals(20, drawn.size, "every photo kept")
        assertEquals(20, broken.calls, "each photo tried once")
        assertEquals(GameError.SortingUnavailable, failing.uiState.value.error)
        failing.dismissError()
        failing.importFromGallery(gallery)
        assertEquals(null, failing.uiState.value.error, "said once")
        store.clear()
    }
}
