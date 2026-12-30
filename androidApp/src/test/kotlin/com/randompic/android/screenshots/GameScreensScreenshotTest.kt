package com.randompic.android.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.randompic.android.ui.ConnectionConfirmDialog
import com.randompic.android.ui.EndGameDialog
import com.randompic.android.ui.LeaveDialog
import com.randompic.android.ui.ImportFiltersDialog
import com.randompic.android.ui.LicensesScreen
import com.randompic.android.ui.LobbyScreen
import com.randompic.android.ui.RevealScreen
import com.randompic.android.ui.RoundScreen
import com.randompic.android.ui.ScoreScreen
import com.randompic.android.ui.StartScreen
import com.randompic.android.ui.TestTags
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.PhotoPreparation
import com.randompic.app.RenewalOffer
import com.randompic.game.GameModePresets
import com.randompic.game.RoundAnswer
import com.randompic.game.RoundResult
import com.randompic.game.ranking
import com.randompic.licenses.EmbeddedNotice
import com.randompic.licenses.License
import com.randompic.licenses.OpenSourceNotices
import com.randompic.licenses.ShippedLibrary
import com.randompic.media.AlbumChoice
import com.randompic.media.AlbumSummary
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.model.Player
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Each game screen, drawn on the JVM and compared with its reference image in
 * `androidApp/src/test/screenshots/` (issue #75). A screen that changes on purpose needs its
 * references recorded again: `./gradlew :androidApp:recordRoborazziDebug`.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class GameScreensScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val alice = Player("alice", "Alice", "local", isHost = true)
    private val bob = Player("bob", "Bob", "e1", isHost = false)
    private val chloe = Player("chloe", "Chloé", "e2", isHost = false)

    private fun capture(name: String, content: @Composable () -> Unit) {
        compose.setContent { RandomPicTheme(content) }
        compose.waitForIdle()
        reportingScreenshotFailure(name) { compose.onRoot().captureRoboImage(referencePath(name)) }
    }

    @Composable
    private fun Start() =
        StartScreen("Alice", discovering = false, connecting = false, endpoints = emptyList(), {}, {}, {}, {}, {})

    /** The host still chooses their photos, Bob is ready, Chloé confirmed too few. */
    @Composable
    private fun LobbyAsHost() = LobbyScreen(
        players = listOf(alice, bob, chloe),
        manifestSizes = mapOf("alice" to 0, "bob" to 50, "chloe" to 12),
        isHost = true,
        currentMode = GameModePresets.Competitive,
        modes = GameModePresets.beta,
        canStart = true,
        onChoosePhotosClicked = {},
        onStartGameClicked = {},
        onModeChanged = {},
        onBackClicked = {},
        onFiltersClicked = {}
    )

    @Composable
    private fun RoundWhileThePhotoArrives() =
        RoundScreen(
            null, "m1", listOf(alice, bob, chloe), hasVoted = false, secondsRemaining = null, onVoteSubmitted = {},
            isOpen = false, roundNumber = 3, totalRounds = 10, isHost = true
        )

    @Composable
    private fun RevealForTheHost() = RevealScreen(
        null, "Bob", isHost = true, onNextRoundClicked = {},
        roundNumber = 3, totalRounds = 10,
        result = RoundResult(
            RoundAnswer.RIGHT, earned = 1,
            ranking = ranking(
                listOf(alice, bob, chloe), mapOf("alice" to 2, "bob" to 4, "chloe" to 2), mapOf("alice" to 1, "bob" to 2)
            )
        ),
        localPlayerId = "alice"
    )

    /** The fullest result: eight players, long names, and the biggest numbers of the modes to come. */
    @Composable
    private fun RevealWithEightPlayers() {
        val names = listOf("Maximilien", "Bob", "Chloé", "Dan", "Emma", "Farid", "Gabrielle", "Hugo")
        val scores = listOf(48, 36, 36, 24, 18, 12, 6, 0)
        val players = names.map { Player(it, it, it, isHost = it == "Bob") }
        RevealScreen(
            null, "Gabrielle", isHost = true, onNextRoundClicked = {},
            roundNumber = 9, totalRounds = 10,
            result = RoundResult(
                RoundAnswer.WRONG, earned = 0,
                ranking = ranking(players, names.zip(scores).toMap(), mapOf("Maximilien" to 12, "Dan" to 6, "Gabrielle" to 5))
            ),
            localPlayerId = "Bob"
        )
    }

    @Composable
    private fun Scores() = ScoreScreen(
        mapOf("alice" to 1, "bob" to 3, "chloe" to 2), listOf(alice, bob, chloe), isHost = true, showScores = true, onReturnToLobbyClicked = {}
    )

    private val licenses = OpenSourceNotices(
        libraries = listOf(
            ShippedLibrary("androidx.activity:activity", "Activity", "1.13.0", null, null, listOf(License("Apache-2.0", "The Apache License, Version 2.0", null))),
            ShippedLibrary("org.jetbrains.kotlin:kotlin-stdlib", "Kotlin Stdlib", "2.5.0", null, null, listOf(License("Apache-2.0", "The Apache License, Version 2.0", null))),
            ShippedLibrary(
                "com.google.android.gms:play-services-nearby", "play-services-nearby", "19.5.1", null, null,
                listOf(License("ASDKL", "Android Software Development Kit License", "https://developer.android.com/studio/terms.html")),
            ),
        ),
        embedded = listOf(EmbeddedNotice("Dagger", listOf("com.google.android.gms:play-services-nearby"), "Apache License")),
    )

    @Composable
    private fun Licenses() = LicensesScreen(licenses, licenseText = { APACHE_START }, onBack = {})

    private fun captureLicenseText(name: String) {
        compose.setContent { RandomPicTheme { Licenses() } }
        compose.onNodeWithText("Activity").performClick()
        compose.waitForIdle()
        reportingScreenshotFailure(name) { compose.onRoot().captureRoboImage(referencePath(name)) }
    }

    private fun captureConnectionDialog(name: String) {
        compose.setContent { RandomPicTheme { ConnectionConfirmDialog(PendingConnection("e1", "Bob", "4821"), {}, {}) } }
        compose.waitForIdle()
        // The dialog is a window of its own: capture the whole screen, not one compose root.
        reportingScreenshotFailure(name) { captureScreenRoboImage(referencePath(name)) }
    }

    @Test
    fun start() = capture("start") { Start() }

    @Test
    fun startWhileJoining() = capture("start_joining") {
        StartScreen(
            "Bob",
            discovering = true,
            connecting = false,
            endpoints = listOf(DiscoveredEndpoint("e1", "Alice's game"), DiscoveredEndpoint("e2", "Chloé's game")),
            {}, {}, {}, {}, {}
        )
    }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun connectingInFrench() = capture("start_connecting_fr") {
        StartScreen("Bob", discovering = false, connecting = true, endpoints = emptyList(), {}, {}, {}, {}, {})
    }

    /** The guest's question before they leave (issue #235). */
    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun leaveDialogInFrench() {
        compose.setContent { RandomPicTheme { LeaveDialog(isHost = false, onConfirm = {}, onDismiss = {}) } }
        compose.waitForIdle()
        reportingScreenshotFailure("leave_dialog_fr") { captureScreenRoboImage(referencePath("leave_dialog_fr")) }
    }

    /** The host's question before the game ends for everyone (issue #234). */
    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun endGameDialogInFrench() {
        compose.setContent { RandomPicTheme { EndGameDialog(onConfirm = {}, onLeave = {}, onDismiss = {}) } }
        compose.waitForIdle()
        reportingScreenshotFailure("end_game_dialog_fr") { captureScreenRoboImage(referencePath("end_game_dialog_fr")) }
    }

    @Test
    fun connectionDialog() = captureConnectionDialog("connection_dialog")

    @Test
    fun importFiltersDialog() {
        compose.setContent {
            RandomPicTheme {
                ImportFiltersDialog(
                    filters = ImportFilters(ImportPeriod.LAST_YEAR, AlbumChoice.EXCEPT, setOf("WhatsApp Images")),
                    albums = listOf(AlbumSummary("Camera", 1_204), AlbumSummary("WhatsApp Images", 312), AlbumSummary("Download", 18)),
                    onFiltersChanged = {},
                    onDismiss = {}
                )
            }
        }
        compose.waitForIdle()
        reportingScreenshotFailure("import_filters_dialog") { captureScreenRoboImage(referencePath("import_filters_dialog")) }
    }

    @Test
    fun lobbyAsHost() = capture("lobby_host") { LobbyAsHost() }

    @Test
    fun lobbyAsGuest() = capture("lobby_guest") {
        LobbyScreen(
            players = listOf(alice, bob),
            manifestSizes = mapOf("alice" to 50, "bob" to 0),
            isHost = false,
            currentMode = GameModePresets.Competitive,
            modes = GameModePresets.beta,
            canStart = false,
            onChoosePhotosClicked = {},
            onStartGameClicked = {},
            onModeChanged = {},
            onBackClicked = {}
        )
    }

    /** The host's photos are confirmed, 12 of them ready so far (issue #179). */
    @Composable
    private fun LobbyWhileThePhotosArePrepared() = LobbyScreen(
        players = listOf(alice, bob, chloe),
        manifestSizes = mapOf("alice" to 0, "bob" to 50, "chloe" to 12),
        isHost = true,
        currentMode = GameModePresets.Competitive,
        modes = GameModePresets.beta,
        canStart = false,
        onChoosePhotosClicked = {},
        onStartGameClicked = {},
        onModeChanged = {},
        onBackClicked = {},
        onFiltersClicked = {},
        canChoosePhotos = false,
        photoPreparation = PhotoPreparation(done = 12, total = 50)
    )

    /** A guest whose photos are confirmed, after a game that showed 17 of them (spec §4). */
    @Composable
    private fun LobbyWithARenewal() = LobbyScreen(
        players = listOf(alice, bob),
        manifestSizes = mapOf("alice" to 50, "bob" to 50),
        isHost = false,
        currentMode = GameModePresets.Competitive,
        modes = GameModePresets.beta,
        canStart = false,
        onChoosePhotosClicked = {},
        onStartGameClicked = {},
        onModeChanged = {},
        onBackClicked = {},
        canChoosePhotos = false,
        renewalOffer = RenewalOffer(shownPhotos = 17, newPhotos = 17)
    )

    /** The host after a game: they can invite everyone to add photos (issue #208). */
    @Composable
    private fun LobbyAfterAGame(invited: Boolean) = LobbyScreen(
        players = listOf(alice, bob, chloe),
        manifestSizes = mapOf("alice" to 50, "bob" to 50, "chloe" to 50),
        isHost = true,
        currentMode = GameModePresets.Competitive,
        modes = GameModePresets.beta,
        canStart = true,
        onChoosePhotosClicked = {},
        onStartGameClicked = {},
        onModeChanged = {},
        onBackClicked = {},
        onFiltersClicked = {},
        canChoosePhotos = false,
        canOfferRenewal = !invited,
        renewalOfferedToEveryone = invited
    )

    @Test
    fun lobbyAfterAGame() = capture("lobby_invite") { LobbyAfterAGame(invited = false) }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun lobbyAfterAGameInFrench() = capture("lobby_invite_fr") { LobbyAfterAGame(invited = false) }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun lobbyOnceEveryoneIsInvitedInFrench() = capture("lobby_invited_fr") { LobbyAfterAGame(invited = true) }

    @Test
    fun lobbyWhileThePhotosArePrepared() = capture("lobby_preparing") { LobbyWhileThePhotosArePrepared() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun lobbyWhileThePhotosArePreparedInFrench() = capture("lobby_preparing_fr") { LobbyWhileThePhotosArePrepared() }

    @Test
    fun lobbyWithARenewal() = capture("lobby_renewal") { LobbyWithARenewal() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun lobbyWithARenewalInFrench() = capture("lobby_renewal_fr") { LobbyWithARenewal() }

    @Test
    fun roundWhileThePhotoArrives() = capture("round_loading") { RoundWhileThePhotoArrives() }

    @Test
    fun roundWithThePhoto() {
        val uri = samplePhoto().toURI().toString()
        compose.setContent {
            RandomPicTheme {
                RoundScreen(
                    uri, "m1", listOf(alice, bob, chloe), hasVoted = false, secondsRemaining = 12, onVoteSubmitted = {},
                    roundNumber = 3, totalRounds = 10, isHost = true
                )
            }
        }
        // The photo is decoded off the main thread: wait until it replaces the placeholder.
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag(TestTags.ROUND_PHOTO)).fetchSemanticsNodes().isNotEmpty()
        }
        reportingScreenshotFailure("round_photo") { compose.onRoot().captureRoboImage(referencePath("round_photo")) }
    }

    @Test
    fun roundAfterVoting() = capture("round_voted") {
        RoundScreen(
            null, "m1", listOf(alice, bob), hasVoted = true, secondsRemaining = 3, onVoteSubmitted = {},
            roundNumber = 3, totalRounds = 10
        )
    }

    @Test
    fun revealForTheHost() = capture("reveal_host") { RevealForTheHost() }

    @Test
    fun revealForAGuest() = capture("reveal_guest") {
        RevealScreen(
            null, "Bob", isHost = false, onNextRoundClicked = {},
            roundNumber = 3, totalRounds = 10,
            // Casual keeps no score: only whether the player found it.
            result = RoundResult(RoundAnswer.NONE, earned = null, ranking = emptyList()), localPlayerId = "chloe"
        )
    }

    @Test
    fun revealWithEightPlayers() = capture("reveal_eight_players") { RevealWithEightPlayers() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun revealWithEightPlayersAndLargeText() = capture("reveal_eight_players_large_text_fr") { RevealWithEightPlayers() }

    @Test
    fun scores() = capture("scores") { Scores() }

    @Test
    fun scoresWithoutPoints() = capture("scores_without_points") {
        ScoreScreen(emptyMap(), listOf(alice, bob), isHost = false, showScores = false, onReturnToLobbyClicked = {})
    }

    // The same screens on a phone in French (issue #52): the longest texts, and the plurals.

    @Test
    fun licenses() = capture("licenses") { Licenses() }

    @Test
    fun licenseText() = captureLicenseText("license_text")

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun licensesInFrench() = capture("licenses_fr") { Licenses() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun startInFrench() = capture("start_fr") { Start() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun connectionDialogInFrench() = captureConnectionDialog("connection_dialog_fr")

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun lobbyAsHostInFrench() = capture("lobby_host_fr") { LobbyAsHost() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun roundInFrench() = capture("round_loading_fr") { RoundWhileThePhotoArrives() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun revealInFrench() = capture("reveal_host_fr") { RevealForTheHost() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun scoresInFrench() = capture("scores_fr") { Scores() }

    // At a font size of 200 % (issue #52), in French, whose texts are the longest: every screen
    // stays readable.

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun startWithLargeText() = capture("start_large_text_fr") { Start() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun connectionDialogWithLargeText() = captureConnectionDialog("connection_dialog_large_text_fr")

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun lobbyWithLargeText() = capture("lobby_host_large_text_fr") { LobbyAsHost() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun roundWithLargeText() = capture("round_loading_large_text_fr") { RoundWhileThePhotoArrives() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun revealWithLargeText() = capture("reveal_host_large_text_fr") { RevealForTheHost() }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun scoresWithLargeText() = capture("scores_large_text_fr") { Scores() }

    /** A fixed picture (four colored quarters), written where the app's cache would hold a received photo. */
    private fun samplePhoto(): File {
        val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        listOf(Color.rgb(230, 80, 60), Color.rgb(60, 160, 90), Color.rgb(60, 110, 220), Color.rgb(240, 200, 60))
            .forEachIndexed { i, color ->
                paint.color = color
                val left = (i % 2) * 80f
                val top = (i / 2) * 60f
                canvas.drawRect(left, top, left + 80f, top + 60f, paint)
            }
        val file = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "round-photo.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }
}

/** The start of the Apache license, as LICENSES/Apache-2.0.txt has it. */
private const val APACHE_START = """                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document."""
