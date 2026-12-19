package com.randompic.android.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.PhotoReview
import com.randompic.app.ReviewPhoto
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * The photo review (issue #206): a tap takes a photo out, undo and confirm reach the game, a long
 * press shows a photo large only while held, and TalkBack can do all of it with its own actions.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PhotoReviewScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val photos = (1..6).map { ReviewPhoto("file:///photos/$it.jpg") }
    private val turnedDown = mutableListOf<String>()
    private var undone = 0
    private var confirmed = 0
    private var closed = 0
    private var pickedMore = 0

    private fun show(review: PhotoReview = PhotoReview(photos, wanted = 6), canPickMore: Boolean = false) = compose.setContent {
        RandomPicTheme {
            PhotoReviewScreen(
                review = review,
                onPhotoTurnedDown = { turnedDown += it },
                onUndo = { undone++ },
                onConfirm = { confirmed++ },
                onBack = { closed++ },
                onPickMore = if (canPickMore) ({ pickedMore++ }) else null
            )
        }
    }

    @Test
    fun aTapTakesThePhotoOut() {
        show()

        compose.onNodeWithTag(TestTags.reviewPhoto(1)).performClick()

        assertEquals(listOf("file:///photos/2.jpg"), turnedDown)
    }

    @Test
    fun undoPutsBackTheLastPhotoTakenOut() {
        show(PhotoReview(photos, wanted = 6, canUndo = true))

        compose.onNodeWithText("Undo").performClick()

        assertEquals(1, undone)
    }

    @Test
    fun undoWaitsForAPhotoTakenOut() {
        show()

        compose.onNodeWithText("Undo").assertIsNotEnabled()
    }

    @Test
    fun confirmingSaysHowManyPhotosItSends() {
        show()

        compose.onNodeWithText("CONFIRM MY 6 PHOTOS").performClick()

        assertEquals(1, confirmed)
    }

    @Test
    fun confirmingWaitsWhilePhotosAreDrawn() {
        show(PhotoReview(photos, wanted = 6, drawing = true))

        compose.onNodeWithText("CONFIRM MY 6 PHOTOS").assertIsNotEnabled()
    }

    @Test
    fun backClosesTheReview() {
        show()

        compose.onNodeWithText("Back").performClick()

        assertEquals(1, closed)
        assertEquals(0, confirmed)
    }

    @Test
    fun aLongPressShowsThePhotoLargeUntilTheFingerLifts() {
        show()

        compose.onNodeWithTag(TestTags.reviewPhoto(0)).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertExists()
        compose.onNodeWithTag(TestTags.reviewPhoto(0)).performTouchInput { up() }

        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertDoesNotExist()
        assertEquals(emptyList(), turnedDown)
    }

    @Test
    fun talkBackEnlargesAPhotoUntilItIsClosed() {
        show()

        compose.onNodeWithTag(TestTags.reviewPhoto(1)).performCustomAccessibilityActionWithLabel("Enlarge")
        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertContentDescriptionEquals("Enlarged photo")
        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).performSemanticsAction(SemanticsActions.OnClick)

        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertDoesNotExist()
        assertEquals(emptyList(), turnedDown)
    }

    @Test
    fun aTapClosesAPhotoThatTalkBackEnlarged() {
        show()

        compose.onNodeWithTag(TestTags.reviewPhoto(1)).performCustomAccessibilityActionWithLabel("Enlarge")
        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).performClick()

        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertDoesNotExist()
        assertEquals(emptyList(), turnedDown)
    }

    @Test
    fun talkBackReadsEachPhotoAndTakesItOutWithItsAction() {
        show(PhotoReview(listOf(ReviewPhoto("a"), ReviewPhoto("b", isNew = true)), wanted = 2))
        val takesOut = SemanticsMatcher("takes the photo out") { it.config[SemanticsActions.OnClick].label == "Take out" }

        compose.onNodeWithTag(TestTags.reviewPhoto(0)).assertContentDescriptionEquals("Photo 1 of 2").assert(takesOut)
        compose.onNodeWithTag(TestTags.reviewPhoto(1)).assertContentDescriptionEquals("New photo 2 of 2")
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("b"), turnedDown)
    }

    @Test
    fun morePhotosCanBePickedWhileThePoolIsShort() {
        show(PhotoReview(photos, wanted = 50), canPickMore = true)

        compose.onNodeWithText("6 of 50 photos").assertExists()
        compose.onNodeWithText("Pick more photos").performClick()

        assertEquals(1, pickedMore)
    }

    @Test
    fun nothingMoreToPickOnceThePoolIsFull() {
        show(canPickMore = true)

        compose.onNodeWithText("Pick more photos").assertDoesNotExist()
        compose.onNodeWithText("CONFIRM MY 6 PHOTOS").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "fr")
    fun inFrenchTheReviewConfirmsAndEnlargesInFrench() {
        show()

        compose.onNodeWithText("6 photos sur 6").assertExists()
        compose.onNodeWithTag(TestTags.reviewPhoto(0)).performCustomAccessibilityActionWithLabel("Agrandir")
        compose.onNodeWithTag(TestTags.ENLARGED_PHOTO).assertContentDescriptionEquals("Photo agrandie")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("VALIDER MES 6 PHOTOS").performClick()

        assertEquals(1, confirmed)
    }
}
