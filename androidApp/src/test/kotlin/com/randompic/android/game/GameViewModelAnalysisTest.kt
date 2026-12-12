package com.randompic.android.game

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.app.GameError
import com.randompic.media.AnalysisProgress
import com.randompic.media.AnalysisStore
import com.randompic.media.ImportFilters
import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.SessionState
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The lobby analyzes the gallery ahead of the import, and remembers it between launches (issue #37). */
@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelAnalysisTest {

    private val stores = mutableListOf<ViewModelStore>()
    private val player = InMemoryPlayerStore()

    /** The file of a real phone: shared by the view models of successive launches. */
    private val disk = object : AnalysisStore {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun delete() { text = null }
    }

    /** Every third photo is a document; it counts what it looked at. [gate] holds it back when set. */
    private class Classifier(var gate: CompletableDeferred<Unit>? = null) : PhotoClassifier {
        val classified = mutableListOf<String>()
        var cancelled = false
        override val categories = setOf(PhotoCategory.DOCUMENT)
        override val version = "test-model-1"
        override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
            try {
                gate?.await()
            } catch (stop: kotlinx.coroutines.CancellationException) {
                cancelled = true
                throw stop
            }
            classified += photo.id
            val n = photo.id.removePrefix("g").toInt()
            return PhotoAnalysis(if (n % 3 == 0) setOf(PhotoCategory.DOCUMENT) else emptySet())
        }
    }

    private class Gallery(var count: Int) : MediaSource {
        override val access = MediaAccess.FULL
        override suspend fun listPhotos() =
            List(count) { PhotoInfo(id = "g$it", uri = "content://g$it", takenAtMs = it.toLong(), modifiedAtMs = 0) }
    }

    private val gallery = Gallery(60)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        Dispatchers.resetMain()
    }

    /** A new launch of the app: a view model over the same [disk], with [classifier]. */
    private fun launch(classifier: PhotoClassifier, sessions: FakeSessionFactory = FakeSessionFactory()): Pair<GameViewModel, FakeSessionFactory> {
        val store = ViewModelStore().also { stores += it }
        val factory = viewModelFactory {
            initializer { GameViewModel(player, sessions, FakeMediaPreparer(), classifier = classifier, analysisStore = disk) }
        }
        return ViewModelProvider.create(store, factory)[GameViewModel::class] to sessions
    }

    private fun GameViewModel.inLobby(sessions: FakeSessionFactory): GameViewModel {
        hostGame()
        sessions.hosts.last().state.update { state ->
            state.copy(session = state.session.copy(mode = state.session.mode.copy(importConstraint = MinimumPhotosConstraint(20))))
        }
        return this
    }

    @Test
    fun theLobbyAnalyzesTheGalleryAndASecondLaunchWithoutNewPhotosAnalyzesNothing() {
        val first = Classifier()
        val (viewModel, sessions) = launch(first)
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)

        assertEquals(60, first.classified.size)
        assertEquals(AnalysisProgress(60, 60), viewModel.uiState.value.galleryAnalysis)

        val second = Classifier()
        val (relaunched, newSessions) = launch(second)
        relaunched.inLobby(newSessions).startGalleryAnalysis(gallery)

        assertEquals(emptyList(), second.classified)
        assertEquals(AnalysisProgress(0, 0), relaunched.uiState.value.galleryAnalysis)
    }

    @Test
    fun aFailingModelStoresNothingAndIsNotTriedAgainInTheBackground() {
        val broken = object : PhotoClassifier {
            var calls = 0
            override val categories = setOf(PhotoCategory.DOCUMENT)
            override val version = "test-model-1"
            override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
                calls++
                error("no model")
            }
        }
        val (viewModel, sessions) = launch(broken)
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)

        assertEquals(1, broken.calls, "stops at the first failure")
        assertEquals(true, viewModel.uiState.value.galleryAnalysis?.classifierFailed)
        assertEquals(GameError.SortingUnavailable, viewModel.uiState.value.error)
        viewModel.startGalleryAnalysis(gallery)
        assertEquals(1, broken.calls, "not tried again in this process")

        val working = Classifier()
        val (relaunched, newSessions) = launch(working)
        relaunched.inLobby(newSessions).startGalleryAnalysis(gallery)
        assertEquals(60, working.classified.size, "the failure was not stored as an analysis")
    }

    @Test
    fun onlyTheNewPhotosAreAnalyzedAtTheNextLaunch() {
        val (viewModel, sessions) = launch(Classifier())
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)

        gallery.count = 65
        val second = Classifier()
        val (relaunched, newSessions) = launch(second)
        relaunched.inLobby(newSessions).startGalleryAnalysis(gallery)

        assertEquals(listOf("g64", "g63", "g62", "g61", "g60"), second.classified)
    }

    @Test
    fun anImportAfterTheLobbyAnalysisClassifiesNothingMore() {
        val classifier = Classifier()
        val (viewModel, sessions) = launch(classifier)
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)
        classifier.classified.clear()

        viewModel.importFromGallery(gallery)

        assertEquals(emptyList(), classifier.classified)
        val drawn = sessions.hosts.single().calls.filter { it.startsWith("media") }
            .flatMap { Regex("prepared://g(\\d+)").findAll(it).map { m -> m.groupValues[1].toInt() }.toList() }
        assertEquals(20, drawn.size)
        assertTrue(drawn.none { it % 3 == 0 }, "no document: $drawn")
    }

    @Test
    fun clearingTheAnalysisDeletesTheStoredFileAndTheNextLobbyAnalyzesAgain() {
        val (viewModel, sessions) = launch(Classifier())
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)

        viewModel.clearGalleryAnalysis()

        assertNull(disk.text)
        assertNull(viewModel.uiState.value.galleryAnalysis)
        val second = Classifier()
        val (relaunched, newSessions) = launch(second)
        relaunched.inLobby(newSessions).startGalleryAnalysis(gallery)
        assertEquals(60, second.classified.size)
    }

    @Test
    fun analyzingAgainStartsFromTheBeginning() {
        val classifier = Classifier()
        val (viewModel, sessions) = launch(classifier)
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)
        classifier.classified.clear()

        viewModel.analyzeGalleryAgain(gallery)

        assertEquals(60, classifier.classified.size)
    }

    @Test
    fun theAnalysisStopsWhenTheGameStarts() {
        val gate = CompletableDeferred<Unit>()
        val classifier = Classifier(gate)
        val (viewModel, sessions) = launch(classifier)
        viewModel.inLobby(sessions).startGalleryAnalysis(gallery)

        sessions.hosts.single().state.update { it.copy(session = it.session.copy(state = SessionState.IN_ROUND)) }
        gate.complete(Unit)

        assertTrue(classifier.cancelled)
        assertEquals(emptyList(), classifier.classified)
    }

    @Test
    fun outsideTheLobbyOrWithNothingLeftOutThereIsNothingToAnalyze() {
        val classifier = Classifier()
        val (viewModel, sessions) = launch(classifier)
        viewModel.startGalleryAnalysis(gallery)
        assertEquals(emptyList(), classifier.classified, "no session yet")

        viewModel.inLobby(sessions)
        viewModel.changeImportFilters(ImportFilters(excludedCategories = emptySet()))
        viewModel.startGalleryAnalysis(gallery)
        assertEquals(emptyList(), classifier.classified, "no category left out")
    }
}
