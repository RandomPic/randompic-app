package com.randompic.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.media.AlbumChoice
import com.randompic.media.AlbumSummary
import com.randompic.media.AnalysisProgress
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The player's filter settings in the lobby (issue #35), on the JVM. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ImportFiltersDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private val albums = listOf(AlbumSummary("Camera", 40), AlbumSummary("Moi", 12))
    private val changes = mutableListOf<ImportFilters>()

    private fun show(
        filters: ImportFilters,
        albums: List<AlbumSummary> = this.albums,
        categories: Set<PhotoCategory> = emptySet()
    ) {
        compose.setContent {
            RandomPicTheme { ImportFiltersDialog(filters, albums, onFiltersChanged = { changes += it }, onDismiss = {}, availableCategories = categories) }
        }
    }

    @Test
    fun screenshotsAndPeriodChangeWithOneTap() {
        show(ImportFilters())

        compose.onNodeWithTag(TestTags.SCREENSHOTS_SWITCH).performScrollTo().performClick()
        compose.onNodeWithText("In the last 3 years").performScrollTo().performClick()

        assertEquals(
            listOf(ImportFilters(excludeScreenshots = false), ImportFilters(period = ImportPeriod.LAST_3_YEARS)),
            changes
        )
    }

    @Test
    fun foldersAreListedOnlyOnceTheyAreChosenOrLeftOut() {
        show(ImportFilters())
        compose.onNodeWithText("Moi (12)").assertDoesNotExist()

        compose.onNodeWithText("All folders but these").performScrollTo().performClick()

        assertEquals(ImportFilters(albumChoice = AlbumChoice.EXCEPT), changes.single())
    }

    @Test
    fun aTapOnAFolderChoosesItOrLeavesItOut() {
        show(ImportFilters(albumChoice = AlbumChoice.EXCEPT, chosenAlbums = setOf("Camera")))

        compose.onNodeWithText("Moi (12)").performScrollTo().performClick()
        compose.onNodeWithText("Camera (40)").performScrollTo().performClick()

        assertEquals(setOf("Camera", "Moi"), changes[0].chosenAlbums)
        assertEquals(emptySet(), changes[1].chosenAlbums)
    }

    @Test
    fun onlyTheseFoldersWithNoneChosenAsksForOne() {
        show(ImportFilters(albumChoice = AlbumChoice.ONLY))

        compose.onNodeWithText("Choose at least one folder.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun withoutGalleryAccessTheFoldersCannotBeChosen() {
        show(ImportFilters(albumChoice = AlbumChoice.EXCEPT), albums = emptyList())

        compose.onNodeWithText("Allow access to your gallery to choose folders.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun everyPeriodAndFolderChoiceHasItsLabel() {
        assertEquals(ImportPeriod.entries.size, ImportPeriod.entries.map(::periodLabel).toSet().size)
        assertEquals(AlbumChoice.entries.size, AlbumChoice.entries.map(::albumChoiceLabel).toSet().size)
    }

    @Test
    fun theClassifiersCategoriesCanBeKeptOrLeftOut() {
        show(ImportFilters(), categories = setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN))

        compose.onNodeWithText("Leave out documents and papers").performScrollTo().performClick()

        assertEquals(setOf(PhotoCategory.SCREEN), changes.single().excludedCategories)
    }

    @Test
    fun withoutAClassifierNoCategoryIsOffered() {
        show(ImportFilters())

        compose.onNodeWithTag(TestTags.category(PhotoCategory.DOCUMENT)).assertDoesNotExist()
    }

    /** The settings with the analysis section of issue #37, recording the taps on its buttons. */
    private fun showAnalysis(analysis: AnalysisProgress?, taps: MutableList<String>) {
        compose.setContent {
            RandomPicTheme {
                ImportFiltersDialog(
                    ImportFilters(), albums, onFiltersChanged = {}, onDismiss = {},
                    availableCategories = setOf(PhotoCategory.DOCUMENT),
                    analysis = analysis,
                    onAnalyzeAgain = { taps += "again" },
                    onClearAnalysis = { taps += "clear" }
                )
            }
        }
    }

    @Test
    fun theAnalysisCanBeRunAgainOrForgotten() {
        val taps = mutableListOf<String>()
        showAnalysis(AnalysisProgress(analyzed = 12, toAnalyze = 40), taps)

        compose.onNodeWithText("Sorting your photos: 12 of 40").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ANALYZE_AGAIN).performScrollTo().performClick()
        compose.onNodeWithTag(TestTags.CLEAR_ANALYSIS).performScrollTo().performClick()

        assertEquals(listOf("again", "clear"), taps)
    }

    @Test
    fun theAnalysisSaysWhenItIsDoneOrCouldNotRun() {
        showAnalysis(AnalysisProgress(analyzed = 40, toAnalyze = 40), mutableListOf())
        compose.onNodeWithTag(TestTags.ANALYSIS_STATUS).performScrollTo()
        compose.onNodeWithText("Your photos are sorted. Only new photos will be sorted next time.").assertIsDisplayed()
    }

    @Test
    fun aClassifierThatFailedIsReported() {
        showAnalysis(AnalysisProgress(analyzed = 3, toAnalyze = 40, classifierFailed = true), mutableListOf())
        compose.onNodeWithTag(TestTags.ANALYSIS_STATUS).performScrollTo()
        compose.onNodeWithText("Photos could not be sorted on this phone. They are all kept.").assertIsDisplayed()
    }

    @Test
    fun withoutCategoriesThereIsNoAnalysisToShow() {
        show(ImportFilters())

        compose.onNodeWithTag(TestTags.ANALYSIS_STATUS).assertDoesNotExist()
    }
}
