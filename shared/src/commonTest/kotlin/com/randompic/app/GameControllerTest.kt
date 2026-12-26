package com.randompic.app

import com.randompic.app.simulation.FakeNetworkGames
import com.randompic.app.simulation.MediaFiles
import com.randompic.app.simulation.SampleImages
import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.ModeKind
import com.randompic.diagnostics.RecordingDiagnosticLog
import com.randompic.diagnostics.Role as ReportRole
import com.randompic.media.ImportFilters
import com.randompic.media.MediaAccess
import com.randompic.media.MediaPreparer
import com.randompic.media.MediaSource
import com.randompic.media.NoClassifier
import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.model.SessionState
import com.randompic.session.ClientSession
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The controller both apps' screens drive (ADR 0014), through a whole game against simulated
 * players: what the iOS and Android screens show at each step. Runs on the JVM, Android and iOS.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GameControllerTest {

    private class InMemoryPlayers : LocalPlayerStore {
        override val playerId = "me"
        override var displayName = ""
        override var importFilters = ImportFilters()
    }

    /** Photos as files, the prepared copies included. */
    private class InMemoryFiles : MediaFiles, MediaPreparer {
        val stored = mutableMapOf<String, ByteArray>()
        val preparedFrom = mutableListOf<String>()
        var cleared = 0

        /** How long preparing one photo takes, and the photos that cannot be read. */
        var prepareMs = 0L
        val unreadable = mutableSetOf<String>()
        override fun read(uri: String): ByteArray? = stored[uri]
        override fun save(mediaId: String, bytes: ByteArray): String = "file:///received/$mediaId".also { stored[it] = bytes }
        override fun clear() {
            cleared++
            stored.keys.removeAll { !it.startsWith("content://") }
        }
        override suspend fun prepare(sourceUri: String): String? {
            delay(prepareMs)
            if (sourceUri in unreadable) return null
            preparedFrom += sourceUri
            return stored[sourceUri]?.let { bytes -> "file:///prepared/${sourceUri.hashCode()}".also { stored[it] = bytes } }
        }
    }

    /** A gallery of [size] photos, each stored with bytes of its own; every 4th is a screenshot. */
    private class FakeGallery(size: Int, files: InMemoryFiles) : MediaSource {
        val photos = List(size) { i ->
            PhotoInfo(id = "p$i", uri = "content://gallery/$i", takenAtMs = null, modifiedAtMs = 0, isScreenshot = i % 4 == 0)
        }

        init {
            photos.forEachIndexed { i, photo -> files.stored[photo.uri] = byteArrayOf(i.toByte(), (i shr 8).toByte()) }
        }

        override val access = MediaAccess.FULL
        override suspend fun listPhotos(): List<PhotoInfo> = photos
    }

    /** The radio is never used here: every game is simulated. */
    private object NoRadio : SessionFactory {
        override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession = error("no radio in this test")
        override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession = error("no radio in this test")
        override fun release() = Unit
    }

    private val players = InMemoryPlayers()
    private val files = InMemoryFiles()

    /** Finds nothing in any photo, one second each: the sorting on a slow phone. */
    private val slowClassifier = object : PhotoClassifier {
        override val categories = setOf(PhotoCategory.DOCUMENT)
        override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
            delay(1_000)
            return PhotoAnalysis(emptySet())
        }
    }

    /** What the game leaves in the log of a bug report (issue #53). */
    private val log = RecordingDiagnosticLog { 0L }

    private fun TestScope.controller(
        withSimulatedGames: Boolean = true,
        classifier: PhotoClassifier = NoClassifier
    ): GameController {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val games = FakeNetworkGames(
            files = files,
            sampleImages = SampleImages { _, player, photo -> byteArrayOf(player.toByte(), photo.toByte()) },
            clock = { testScheduler.currentTime },
            random = Random(47),
            photosPerPlayer = 2,
            voteDelayMs = 500L..1_500L
        )
        return GameController(
            players = players,
            sessions = NoRadio,
            preparer = files,
            scope = scope,
            simulatedGames = games.takeIf { withSimulatedGames },
            clock = { testScheduler.currentTime },
            classifier = classifier,
            diagnostics = log
        )
    }

    private fun TestScope.settle(ms: Long = 3_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun noGameStartsBeforeThePlayerHasAName() = runTest {
        val game = controller()

        game.hostSimulatedGame(2)
        assertEquals(Role.NONE, game.uiState.value.role)

        game.setDisplayName("  ")
        assertEquals("", game.uiState.value.displayName, "a blank name is not a name")
        game.setDisplayName("Antoine")
        assertEquals("Antoine", game.uiState.value.displayName)
        game.close()
    }

    @Test
    fun aWholeSimulatedGameAsTheScreensSeeIt() = runTest {
        players.displayName = "Me"
        files.stored["content://gallery/1"] = byteArrayOf(9)
        val game = controller()

        game.hostSimulatedGame(2)
        assertEquals(Role.HOST, game.uiState.value.role)
        assertEquals(SessionState.LOBBY, game.uiState.value.session?.state)

        // Each simulated player asks to join: the screens show one code at a time.
        repeat(2) {
            settle(100)
            assertNotNull(game.uiState.value.pendingConnection, "player ${it + 1} waits for the code check")
            game.acceptConnection()
        }
        game.bringPicked(listOf("content://gallery/1"))
        settle()
        val lobby = game.uiState.value
        assertNull(lobby.pendingConnection)
        assertEquals(listOf("Me", "Ana (sim)", "Ben (sim)"), lobby.session?.players?.map { it.displayName })
        assertTrue(lobby.canStart)

        game.startGame()
        var rounds = 0
        while (game.uiState.value.session?.state == SessionState.IN_ROUND) {
            settle()
            val round = game.uiState.value
            assertNotNull(round.currentRoundUri, "the round's photo is shown")
            assertFalse(round.hasVoted)
            game.submitVote(round.session!!.players.first().id)
            settle(100)
            assertTrue(game.uiState.value.hasVoted)
            assertEquals(SessionState.REVEAL, game.uiState.value.session?.state, "everyone voted")
            game.nextRound()
            rounds++
        }

        assertEquals(5, rounds, "one round per photo")
        assertEquals(SessionState.ENDED, game.uiState.value.session?.state)
        assertEquals(3, game.uiState.value.session?.scores?.size, "a score for each player")

        game.leaveSession()
        assertEquals(Role.NONE, game.uiState.value.role)
        assertNull(game.uiState.value.session)
        assertTrue(files.stored.keys.none { it.startsWith("file:///prepared/") }, "the copies sent go with the session")
        game.close()
    }

    // --- What a bug report says of the games (issue #53) ----------------------------------------

    @Test
    fun aGameLeavesItsStartAndItsEndInTheLogOfABugReport() = runTest {
        files.stored["content://gallery/1"] = byteArrayOf(9)
        val game = lobby()
        game.changeMode(game.availableModes.first { it.name == "Casual" })
        game.bringPicked(listOf("content://gallery/1"))
        settle()
        assertEquals(emptyList(), log.snapshot(), "the lobby is not a game yet")

        game.startGame()
        settle(100)
        assertEquals(listOf<DiagnosticEvent>(DiagnosticEvent.SessionStarted(0, ReportRole.HOST, ModeKind.CASUAL)), log.snapshot())
        val round = assertNotNull(game.uiState.value.session?.roundNumber)

        game.leaveSession()
        assertEquals(DiagnosticEvent.SessionEnded(0, roundsPlayed = round), log.snapshot().last())
        assertEquals(2, log.snapshot().size)
        game.close()
        assertEquals(2, log.snapshot().size, "a game ends once")
    }

    @Test
    fun aPhoneThatCannotSortPhotosSaysSoOnceInTheLogOfABugReport() = runTest {
        val broken = object : PhotoClassifier {
            override val categories = setOf(PhotoCategory.DOCUMENT)
            override suspend fun classify(photo: PhotoInfo): PhotoAnalysis = error("/data/app/model.tflite is missing")
        }
        players.importFilters = ImportFilters(excludedCategories = setOf(PhotoCategory.DOCUMENT))
        val game = lobby(broken)

        game.reviewGalleryPhotos(FakeGallery(80, files))
        settle()

        assertEquals(GameError.SortingUnavailable, game.uiState.value.error)
        assertEquals(listOf<DiagnosticEvent>(DiagnosticEvent.ClassifierUnavailable(0)), log.snapshot())
        game.close()
    }

    // --- Reviewing the photos before they are sent (decision D1, issue #205) ---------------------

    /** Hosts a game that two simulated players joined: the lobby where the review takes place. */
    private fun TestScope.lobby(classifier: PhotoClassifier = NoClassifier): GameController {
        players.displayName = "Me"
        val game = controller(classifier = classifier)
        game.hostSimulatedGame(2)
        repeat(2) {
            settle(100)
            game.acceptConnection()
        }
        settle()
        return game
    }

    /** Photos picked, then confirmed as they are: the shortest way to bring some. */
    private fun GameController.bringPicked(uris: List<String>) {
        reviewPickedPhotos(uris)
        confirmPhotos()
    }

    private fun GameController.reviewed(): List<ReviewPhoto> = assertNotNull(uiState.value.photoReview).photos

    private fun GameController.myPhotosSent(): Int? = uiState.value.session?.manifestSizes?.get("me")

    @Test
    fun nothingIsPreparedOrSentBeforeThePlayerConfirms() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)

        game.reviewGalleryPhotos(gallery)
        settle()

        val review = assertNotNull(game.uiState.value.photoReview)
        assertEquals(50, review.photos.size, "the default minimum, as the simulated game asks for none")
        assertEquals(50, review.wanted)
        assertFalse(review.drawing)
        assertTrue(review.photos.none { it.isNew })
        assertEquals(50, review.photos.map { it.uri }.toSet().size, "no photo twice")
        assertTrue(review.photos.none { gallery.photos[it.uri.substringAfterLast('/').toInt()].isScreenshot })
        assertEquals(emptyList(), files.preparedFrom, "nothing prepared during the review")
        assertNull(game.myPhotosSent(), "no manifest during the review")

        game.confirmPhotos()
        settle()

        assertNull(game.uiState.value.photoReview)
        assertEquals(review.photos.map { it.uri }.toSet(), files.preparedFrom.toSet(), "the confirmed photos, and only them")
        assertEquals(50, game.myPhotosSent())
        assertTrue(game.uiState.value.canStart)
        game.close()
    }

    @Test
    fun aPhotoTurnedDownIsReplacedByANewOneAndUndoPutsItBack() = runTest {
        val game = lobby()
        game.reviewGalleryPhotos(FakeGallery(80, files))
        settle()
        val first = game.reviewed()
        val refused = first[3].uri

        game.turnDownPhoto(refused)
        settle()
        val replacement = game.reviewed()[3]
        assertTrue(replacement.isNew)
        assertTrue(replacement.uri !in first.map { it.uri }, "never a photo already in the pool")
        assertEquals(first.filterIndexed { i, _ -> i != 3 }, game.reviewed().filterIndexed { i, _ -> i != 3 })

        game.turnDownPhoto(replacement.uri)
        settle()
        val second = game.reviewed()[3]
        assertTrue(second.uri != refused && second.uri != replacement.uri, "never a photo turned down")
        assertTrue(game.uiState.value.photoReview!!.canUndo)

        game.undoTurnDown()
        settle()
        assertEquals(replacement, game.reviewed()[3])
        game.undoTurnDown()
        settle()
        assertEquals(first, game.reviewed(), "the pool as it was drawn")
        assertFalse(game.uiState.value.photoReview!!.canUndo)
        game.close()
    }

    @Test
    fun turningDownPhotosUntilTheGalleryRunsOutLeavesThePoolShort() = runTest {
        val game = lobby()
        // 70 photos, 18 of them screenshots: 52 to draw from.
        game.reviewGalleryPhotos(FakeGallery(70, files))
        settle()

        repeat(3) {
            game.turnDownPhoto(game.reviewed()[it].uri)
            settle()
        }

        assertEquals(49, game.reviewed().size, "two replacements, then none left")
        assertEquals(GameError.GalleryShort(found = 49, wanted = 50), game.uiState.value.error)
        game.close()
    }

    @Test
    fun aChangedFilterReplacesOnlyThePhotosItLeavesOut() = runTest {
        players.importFilters = ImportFilters(excludeScreenshots = false)
        val game = lobby()
        val gallery = FakeGallery(400, files)
        game.reviewGalleryPhotos(gallery)
        settle()
        val before = game.reviewed()
        fun isScreenshot(photo: ReviewPhoto) = gallery.photos[photo.uri.substringAfterLast('/').toInt()].isScreenshot
        assertTrue(before.any(::isScreenshot), "a quarter of the gallery is screenshots")

        game.changeImportFilters(ImportFilters(excludeScreenshots = true))
        settle()

        val after = game.reviewed()
        assertEquals(50, after.size)
        before.zip(after).forEach { (was, now) ->
            if (isScreenshot(was)) {
                assertTrue(now.isNew && !isScreenshot(now), "a screenshot gives way to a new photo")
            } else {
                assertEquals(was, now, "a photo the new filter keeps stays")
            }
        }
        game.close()
    }

    @Test
    fun aPhotoTurnedDownNeverLeavesThePhone() = runTest {
        val game = lobby()
        game.reviewGalleryPhotos(FakeGallery(80, files))
        settle()
        val refused = game.reviewed().first().uri

        game.turnDownPhoto(refused)
        game.confirmPhotos()
        settle()

        assertEquals(50, game.myPhotosSent())
        assertTrue(refused !in files.preparedFrom, "never prepared, so it has no id a request could name")
        val refusedBytes = files.stored.getValue(refused)
        assertTrue(
            files.stored.filterKeys { it.startsWith("file:///prepared/") }.values.none { it.contentEquals(refusedBytes) },
            "no copy of it to send"
        )
        game.close()
    }

    @Test
    fun picksFromTheSystemPickerJoinTheReviewAsASummary() = runTest {
        val game = lobby()
        val gallery = FakeGallery(3, files)

        game.reviewPickedPhotos(gallery.photos.map { it.uri })
        settle()
        assertEquals(gallery.photos.map { ReviewPhoto(it.uri) }, game.reviewed())

        game.turnDownPhoto(gallery.photos[1].uri)
        settle()
        assertEquals(listOf(gallery.photos[0].uri, gallery.photos[2].uri), game.reviewed().map { it.uri })
        assertNull(game.uiState.value.error, "the player picked these: nothing to draw instead")

        game.confirmPhotos()
        settle()
        assertEquals(2, game.myPhotosSent())
        assertEquals(listOf(gallery.photos[0].uri, gallery.photos[2].uri), files.preparedFrom)
        game.close()
    }

    @Test
    fun thePoolDoesNotChangeDuringAGame() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        game.bringPicked(listOf(gallery.photos[1].uri))
        settle()
        game.reviewGalleryPhotos(gallery)
        settle()

        game.startGame()
        settle(100)
        assertEquals(SessionState.IN_ROUND, game.uiState.value.session?.state)
        game.confirmPhotos()
        settle()

        assertEquals(1, game.myPhotosSent(), "the photos reviewed wait for the lobby")
        assertNotNull(game.uiState.value.photoReview)
        game.close()
    }

    /** Plays a whole game, every photo of the pool once, and comes back to the lobby. */
    private fun TestScope.playAGame(game: GameController) {
        game.startGame()
        while (game.uiState.value.session?.state == SessionState.IN_ROUND) {
            settle()
            assertNull(game.uiState.value.renewalOffer, "never during a game")
            game.submitVote(game.uiState.value.session!!.players.first().id)
            settle(100)
            game.nextRound()
        }
        game.returnToLobby()
        settle()
    }

    @Test
    fun aThirdOfThePoolShownOffersNewPhotosReviewedAlone() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        val mine = listOf(1, 2, 3, 5, 6, 7).map { gallery.photos[it].uri }
        assertNull(game.uiState.value.confirmedPhotos("me"), "choosing their photos")
        game.reviewPickedPhotos(mine)
        game.confirmPhotos()
        settle()
        assertEquals(6, game.uiState.value.confirmedPhotos("me"))
        assertEquals(2, game.uiState.value.confirmedPhotos("simulated-1"))
        assertNull(game.uiState.value.renewalOffer, "nothing shown yet")

        // One round per photo: the game shows all six.
        playAGame(game)
        assertEquals(RenewalOffer(shownPhotos = 6, newPhotos = 6), game.uiState.value.renewalOffer)

        game.acceptRenewal(gallery)
        settle()
        val renewal = assertNotNull(game.uiState.value.photoReview)
        assertTrue(renewal.renewal)
        assertEquals(6, renewal.photos.size)
        assertTrue(renewal.photos.none { it.uri in mine }, "only new photos, reviewed alone")
        assertNull(game.uiState.value.renewalOffer)

        val refused = renewal.photos.first().uri
        game.turnDownPhoto(refused)
        game.cancelPhotoReview()
        settle()
        assertNotNull(game.uiState.value.renewalOffer, "accepting is up to the player")
        game.acceptRenewal(gallery)
        settle()
        assertTrue(game.reviewed().none { it.uri == refused }, "a photo turned down never comes back in the session")

        game.confirmPhotos()
        settle()
        assertEquals(12, game.uiState.value.confirmedPhotos("me"), "added through the usual manifest")
        assertNull(game.uiState.value.renewalOffer)
        assertTrue(files.preparedFrom.none { it == refused })
        game.close()
    }

    @Test
    fun aDeclinedRenewalWaitsForMorePhotosToComeUp() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        game.reviewPickedPhotos(listOf(1, 2, 3).map { gallery.photos[it].uri })
        game.confirmPhotos()
        settle()
        playAGame(game)
        assertNotNull(game.uiState.value.renewalOffer)

        game.declineRenewal()
        assertNull(game.uiState.value.renewalOffer)

        // The same three photos come up again: nothing new to renew.
        playAGame(game)
        assertNull(game.uiState.value.renewalOffer)
        game.close()
    }

    /** Six of the player's photos, all shown by a first game, and the renewal it offers declined. */
    private fun TestScope.lobbyAfterADeclinedRenewal(gallery: FakeGallery): GameController {
        val game = lobby()
        game.reviewPickedPhotos(listOf(1, 2, 3, 5, 6, 7).map { gallery.photos[it].uri })
        game.confirmPhotos()
        settle()
        assertFalse(game.uiState.value.canOfferRenewal, "no game played yet")
        playAGame(game)
        game.declineRenewal()
        assertNull(game.uiState.value.renewalOffer)
        return game
    }

    @Test
    fun theHostsOfferToEveryoneIsTheirsToAnswerToo() = runTest {
        val gallery = FakeGallery(80, files)
        val game = lobbyAfterADeclinedRenewal(gallery)
        assertTrue(game.uiState.value.canOfferRenewal)

        game.offerRenewalToEveryone()
        settle()
        assertTrue(game.uiState.value.renewalOfferedToEveryone)
        assertFalse(game.uiState.value.canOfferRenewal)
        assertEquals(RenewalOffer(shownPhotos = 6, newPhotos = 6), game.uiState.value.renewalOffer, "even after a refusal")

        game.acceptRenewal(gallery)
        settle()
        assertEquals(6, assertNotNull(game.uiState.value.photoReview).photos.size)
        game.confirmPhotos()
        settle()
        assertEquals(12, game.uiState.value.confirmedPhotos("me"))
        assertNull(game.uiState.value.renewalOffer, "answered")
        game.close()
    }

    @Test
    fun theHostsOfferCanBeDeclinedAndComesBackOnlyWithANewOne() = runTest {
        val game = lobbyAfterADeclinedRenewal(FakeGallery(80, files))
        game.offerRenewalToEveryone()
        settle()
        game.declineRenewal()
        assertNull(game.uiState.value.renewalOffer)
        game.changeMode(game.availableModes.first { it.name == "Casual" })
        settle()
        assertNull(game.uiState.value.renewalOffer, "declined for this lobby")

        // The same photos come up again: only the host's new offer brings the renewal back.
        playAGame(game)
        assertNull(game.uiState.value.renewalOffer)
        game.offerRenewalToEveryone()
        settle()
        assertNotNull(game.uiState.value.renewalOffer)
        game.close()
    }

    @Test
    fun aPlayerWhosePhotosNeverCameUpHasNothingToRenew() = runTest {
        val game = lobby()
        playAGame(game)

        game.offerRenewalToEveryone()
        settle()

        assertTrue(game.uiState.value.renewalOfferedToEveryone)
        assertNull(game.uiState.value.renewalOffer)
        game.close()
    }

    @Test
    fun picksAnswerTheRenewalOfferOfAPlayerWithoutGallery() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        game.reviewPickedPhotos(listOf(1, 2, 3, 5, 6, 7).map { gallery.photos[it].uri })
        game.confirmPhotos()
        settle()
        playAGame(game)
        assertEquals(RenewalOffer(shownPhotos = 6, newPhotos = 6), game.uiState.value.renewalOffer)

        game.acceptRenewalFromPicker(emptyList())
        settle()
        assertNull(game.uiState.value.photoReview, "the player picked nothing")
        assertNotNull(game.uiState.value.renewalOffer)

        val picked = listOf(10, 11, 12).map { gallery.photos[it].uri }
        game.acceptRenewalFromPicker(picked)
        settle()
        val renewal = assertNotNull(game.uiState.value.photoReview)
        assertTrue(renewal.renewal)
        assertEquals(picked, renewal.photos.map { it.uri })
        assertEquals(6, renewal.wanted)
        assertNull(game.uiState.value.renewalOffer)

        game.confirmPhotos()
        settle()
        assertEquals(9, game.uiState.value.confirmedPhotos("me"))
        assertNull(game.uiState.value.renewalOffer, "the renewal answered the photos shown so far")
        game.close()
    }

    @Test
    fun theLobbyOffersToChooseThePhotosUntilThePoolIsConfirmed() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        assertTrue(game.uiState.value.canChoosePhotos)

        game.reviewGalleryPhotos(gallery)
        settle()
        assertFalse(game.uiState.value.canChoosePhotos, "the review is open")
        game.cancelPhotoReview()
        assertTrue(game.uiState.value.canChoosePhotos)

        game.reviewGalleryPhotos(gallery)
        settle()
        game.confirmPhotos()
        settle()
        assertEquals(50, game.myPhotosSent())
        assertFalse(game.uiState.value.canChoosePhotos, "the pool reached the minimum: only a renewal adds photos")
        game.close()
    }

    // --- What the player sees while their photos come (issue #179) --------------------------------

    @Test
    fun eachPhotoShowsAsSoonAsItIsDrawn() = runTest {
        val game = lobby(slowClassifier)

        game.reviewGalleryPhotos(FakeGallery(80, files))
        settle(10_500)
        val drawing = assertNotNull(game.uiState.value.photoReview)
        assertTrue(drawing.drawing)
        assertEquals(10, drawing.photos.size, "a photo a second")

        settle(60_000)
        val drawn = assertNotNull(game.uiState.value.photoReview)
        assertFalse(drawn.drawing)
        assertEquals(50, drawn.photos.size)
        assertEquals(drawing.photos, drawn.photos.take(10), "the photos already shown stay in place")
        game.close()
    }

    @Test
    fun aReviewClosedWhileDrawingDoesNotHoldUpTheNextOne() = runTest {
        val game = lobby(slowClassifier)
        val gallery = FakeGallery(80, files)
        game.reviewGalleryPhotos(gallery)
        settle(2_500)
        game.cancelPhotoReview()

        // The photos picked next need no sorting: they are ready at once.
        game.reviewPickedPhotos(listOf(gallery.photos[1].uri))
        settle(100)

        val review = assertNotNull(game.uiState.value.photoReview)
        assertFalse(review.drawing)
        assertEquals(listOf(gallery.photos[1].uri), review.photos.map { it.uri })
        game.close()
    }

    @Test
    fun theLobbyShowsTheConfirmedPhotosBeingPrepared() = runTest {
        val game = lobby()
        val gallery = FakeGallery(120, files)
        files.prepareMs = 1_000
        game.reviewGalleryPhotos(gallery)
        settle(100)
        assertNull(game.uiState.value.photoPreparation, "nothing is prepared during the review")

        game.confirmPhotos()
        settle(10_500)
        assertEquals(PhotoPreparation(done = 10, total = 50), game.uiState.value.photoPreparation)
        assertNull(game.uiState.value.confirmedPhotos("me"))
        assertFalse(game.uiState.value.canChoosePhotos, "these photos are on their way")
        game.reviewGalleryPhotos(gallery)
        assertNull(game.uiState.value.photoReview, "no second pool drawn meanwhile")

        settle(60_000)
        assertNull(game.uiState.value.photoPreparation)
        assertEquals(50, game.uiState.value.confirmedPhotos("me"))
        assertNull(game.uiState.value.error)
        game.close()
    }

    @Test
    fun photosThatCannotBeReadAreSaidAndCanBeDrawnAgain() = runTest {
        val game = lobby()
        // 49 photos to draw from, screenshots left out: all of them are drawn.
        val gallery = FakeGallery(66, files)
        val unreadable = listOf(1, 2, 3).map { gallery.photos[it].uri }.toSet()
        files.unreadable += unreadable

        game.reviewGalleryPhotos(gallery)
        settle()
        assertEquals(49, game.reviewed().size)
        game.confirmPhotos()
        settle()

        assertEquals(GameError.PhotosUnreadable(3), game.uiState.value.error)
        assertNull(game.uiState.value.photoPreparation)
        assertEquals(46, game.myPhotosSent())
        assertTrue(game.uiState.value.canChoosePhotos, "the pool is short: the player can choose again")

        // Read this time: brought back from iCloud, for instance.
        files.unreadable.clear()
        game.dismissError()
        game.reviewGalleryPhotos(gallery)
        settle()
        assertEquals(unreadable, game.reviewed().map { it.uri }.toSet(), "back in the draw")
        game.confirmPhotos()
        settle()
        assertEquals(49, game.myPhotosSent())
        game.close()
    }

    @Test
    fun anImportThatBringsNothingSaysSo() = runTest {
        val game = lobby()
        val picked = FakeGallery(2, files).photos.map { it.uri }
        files.unreadable += picked

        game.reviewPickedPhotos(picked)
        game.confirmPhotos()
        settle()

        assertEquals(GameError.PhotosUnreadable(2), game.uiState.value.error)
        assertNull(game.uiState.value.photoPreparation)
        assertNull(game.uiState.value.confirmedPhotos("me"))
        assertTrue(game.uiState.value.canChoosePhotos)

        game.reviewPickedPhotos(picked)
        settle()
        assertEquals(picked, game.reviewed().map { it.uri }, "the same photos can be picked again")
        game.close()
    }

    @Test
    fun photosThePhoneCouldNotCopyFromThePickerAreSaidInTheSessionOnly() = runTest {
        val game = lobby()

        game.reportUnreadablePhotos(2)
        assertEquals(GameError.PhotosUnreadable(2), game.uiState.value.error)

        game.leaveSession()
        game.reportUnreadablePhotos(2)
        assertNull(game.uiState.value.error, "the player left while the photos were copied")
        game.close()
    }

    @Test
    fun leavingWhileThePhotosArePreparedStopsThere() = runTest {
        val game = lobby()
        val gallery = FakeGallery(80, files)
        files.prepareMs = 1_000
        files.unreadable += gallery.photos.map { it.uri }
        game.reviewGalleryPhotos(gallery)
        settle(100)
        game.confirmPhotos()
        settle(2_500)
        assertNotNull(game.uiState.value.photoPreparation)

        game.leaveSession()
        assertNull(game.uiState.value.photoPreparation)
        game.hostSimulatedGame(2)
        settle(60_000)

        assertNull(game.uiState.value.photoPreparation)
        assertNull(game.uiState.value.error, "the photos of the game left are not this one's")
        game.close()
    }

    @Test
    fun withoutSimulatedGamesNothingStarts() = runTest {
        players.displayName = "Me"
        val game = controller(withSimulatedGames = false)

        game.hostSimulatedGame(2)

        assertEquals(Role.NONE, game.uiState.value.role)
        game.close()
    }
}
