package com.randompic.android.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.randompic.android.ui.ConnectionConfirmDialog
import com.randompic.android.ui.ImportFiltersDialog
import com.randompic.android.ui.LobbyScreen
import com.randompic.android.ui.RevealScreen
import com.randompic.android.ui.RoundScreen
import com.randompic.android.ui.ScoreScreen
import com.randompic.android.ui.StartScreen
import com.randompic.android.ui.TestTags
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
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

    @Test
    fun start() = capture("start") {
        StartScreen("Alice", discovering = false, connecting = false, endpoints = emptyList(), {}, {}, {}, {}, {})
    }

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
    fun connectionDialog() {
        compose.setContent { RandomPicTheme { ConnectionConfirmDialog(PendingConnection("e1", "Bob", "4821"), {}, {}) } }
        compose.waitForIdle()
        // The dialog is a window of its own: capture the whole screen, not one compose root.
        reportingScreenshotFailure("connection_dialog") { captureScreenRoboImage(referencePath("connection_dialog")) }
    }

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
    fun lobbyAsHost() = capture("lobby_host") {
        LobbyScreen(
            players = listOf(alice, bob, chloe),
            manifestSizes = mapOf("alice" to 3, "bob" to 1, "chloe" to 0),
            isHost = true,
            currentMode = GameModePresets.Competitive,
            modes = GameModePresets.beta,
            canStart = true,
            onImportClicked = {},
            onStartGameClicked = {},
            onModeChanged = {},
            onBackClicked = {},
            onFiltersClicked = {}
        )
    }

    @Test
    fun lobbyAsGuest() = capture("lobby_guest") {
        LobbyScreen(
            players = listOf(alice, bob),
            manifestSizes = mapOf("alice" to 3, "bob" to 2),
            isHost = false,
            currentMode = GameModePresets.Competitive,
            modes = GameModePresets.beta,
            canStart = false,
            onImportClicked = {},
            onStartGameClicked = {},
            onModeChanged = {},
            onBackClicked = {}
        )
    }

    @Test
    fun roundWhileThePhotoArrives() = capture("round_loading") {
        RoundScreen(null, "m1", listOf(alice, bob, chloe), hasVoted = false, secondsRemaining = 12, onVoteSubmitted = {})
    }

    @Test
    fun roundWithThePhoto() {
        val uri = samplePhoto().toURI().toString()
        compose.setContent {
            RandomPicTheme {
                RoundScreen(uri, "m1", listOf(alice, bob, chloe), hasVoted = false, secondsRemaining = 12, onVoteSubmitted = {})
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
        RoundScreen(null, "m1", listOf(alice, bob), hasVoted = true, secondsRemaining = 3, onVoteSubmitted = {})
    }

    @Test
    fun revealForTheHost() = capture("reveal_host") {
        RevealScreen(null, "Bob", isHost = true, onNextRoundClicked = {})
    }

    @Test
    fun revealForAGuest() = capture("reveal_guest") {
        RevealScreen(null, "Bob", isHost = false, onNextRoundClicked = {})
    }

    @Test
    fun scores() = capture("scores") {
        ScoreScreen(mapOf("alice" to 1, "bob" to 3, "chloe" to 2), listOf(alice, bob, chloe), isHost = true, showScores = true, onReturnToLobbyClicked = {})
    }

    @Test
    fun scoresWithoutPoints() = capture("scores_without_points") {
        ScoreScreen(emptyMap(), listOf(alice, bob), isHost = false, showScores = false, onReturnToLobbyClicked = {})
    }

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
