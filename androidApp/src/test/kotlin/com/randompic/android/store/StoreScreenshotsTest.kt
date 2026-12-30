package com.randompic.android.store

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.randompic.android.screenshots.SCREENSHOT_SDK
import com.randompic.android.screenshots.reportingScreenshotFailure
import com.randompic.android.ui.ImportFiltersDialog
import com.randompic.android.ui.LobbyScreen
import com.randompic.android.ui.RevealScreen
import com.randompic.android.ui.RoundScreen
import com.randompic.android.ui.ScoreScreen
import com.randompic.android.ui.TestTags
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.game.GameModePresets
import com.randompic.game.RoundAnswer
import com.randompic.game.RoundResult
import com.randompic.game.ranking
import com.randompic.media.AlbumChoice
import com.randompic.media.AlbumSummary
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.model.DEFAULT_MIN_PHOTOS
import com.randompic.model.Player
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screenshots of the Google Play listing (issue #54): 1080 x 1920 pixels (a 360 x 640 dp
 * phone at 3x, 9:16), one set per language, kept in `store/play/screenshots/<language>/` and
 * compared like every other screenshot. After a change of screen, `-PrecordScreenshots` draws
 * them again; read them before committing them.
 *
 * The photo of the round is `store/photos/round.jpg`: a CC0 drawing, kept for now. A CC0 photo with
 * no recognizable person may replace it later (store/README.md).
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class StoreScreenshotsTest(private val language: String) {

    @get:Rule
    val compose = createComposeRule()

    private val lea = Player("lea", "Léa", "local", isHost = true)
    private val hugo = Player("hugo", "Hugo", "e1", isHost = false)
    private val chloe = Player("chloe", "Chloé", "e2", isHost = false)
    private val sam = Player("sam", "Sam", "e3", isHost = false)
    private val players = listOf(lea, hugo, chloe, sam)

    private val photo = File("../store/photos/round.jpg").absoluteFile.toURI().toString()

    private fun path(name: String) = "../store/play/screenshots/$language/$name.png"

    private fun capture(name: String, waitForThePhoto: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { RandomPicTheme(content) }
        if (waitForThePhoto) {
            // The photo is decoded off the main thread: wait until it replaces the placeholder.
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(TestTags.ROUND_PHOTO)).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.waitForIdle()
        reportingScreenshotFailure("store_${language}_$name", name) { compose.onRoot().captureRoboImage(path(name)) }
    }

    @Test
    fun round() = capture("1-round", waitForThePhoto = true) {
        RoundScreen(
            photo, "m1", players, hasVoted = false, secondsRemaining = 9, onVoteSubmitted = {},
            roundNumber = 3, totalRounds = 10, isHost = true
        )
    }

    @Test
    fun reveal() = capture("2-reveal", waitForThePhoto = true) {
        RevealScreen(
            photo, chloe.displayName, isHost = true, onNextRoundClicked = {},
            roundNumber = 3, totalRounds = 10,
            result = RoundResult(
                RoundAnswer.RIGHT, earned = 1,
                ranking = ranking(
                    players, mapOf("hugo" to 3, "lea" to 2, "chloe" to 2, "sam" to 1), mapOf("hugo" to 1, "lea" to 1, "chloe" to 2)
                )
            ),
            localPlayerId = lea.id
        )
    }

    @Test
    fun lobby() = capture("3-lobby") {
        // Two players so far: the list of a 640 dp screen shows two and a half rows.
        val arrived = players.take(2)
        LobbyScreen(
            players = arrived,
            manifestSizes = arrived.associate { it.id to DEFAULT_MIN_PHOTOS },
            isHost = true,
            currentMode = GameModePresets.Competitive,
            modes = GameModePresets.beta,
            canStart = true,
            onChoosePhotosClicked = {},
            onStartGameClicked = {},
            onModeChanged = {},
            onBackClicked = {},
            onFiltersClicked = {},
            canChoosePhotos = false
        )
    }

    @Test
    fun scores() = capture("4-scores") {
        ScoreScreen(
            mapOf("hugo" to 7, "lea" to 6, "chloe" to 4, "sam" to 3), players, isHost = true, showScores = true, onReturnToLobbyClicked = {}
        )
    }

    @Test
    fun filters() {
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
        // The dialog is a window of its own: capture the whole screen, not one compose root.
        reportingScreenshotFailure("store_${language}_5-filters", "5-filters") { captureScreenRoboImage(path("5-filters")) }
    }
}

@Config(sdk = [SCREENSHOT_SDK], qualifiers = "fr-rFR-w360dp-h640dp-notnight-xxhdpi")
class StoreScreenshotsFrenchTest : StoreScreenshotsTest("fr-FR")

@Config(sdk = [SCREENSHOT_SDK], qualifiers = "en-rUS-w360dp-h640dp-notnight-xxhdpi")
class StoreScreenshotsEnglishTest : StoreScreenshotsTest("en-US")
