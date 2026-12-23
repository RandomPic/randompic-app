package com.randompic.android.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.randompic.android.ui.PhotoReviewScreen
import com.randompic.android.ui.TestTags
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.PhotoReview
import com.randompic.app.ReviewPhoto
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The photo review (issue #206), drawn on the JVM and compared with its references in
 * `androidApp/src/test/screenshots/`: a pool to confirm, a replacement marked new, a pool short of
 * the minimum, and a photo held large.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [SCREENSHOT_SDK], qualifiers = SCREENSHOT_QUALIFIERS)
class PhotoReviewScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(review: PhotoReview, canPickMore: Boolean = false) = compose.setContent {
        RandomPicTheme {
            PhotoReviewScreen(review, {}, {}, {}, {}, onPickMore = if (canPickMore) ({}) else null)
        }
    }

    /** Waits until every photo in view shows its thumbnail, which is read off the main thread. */
    private fun awaitThumbnails() {
        val cells = SemanticsMatcher("a photo of the review") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("review_photo_") == true
        }
        compose.waitUntil(5_000) {
            val shown = compose.onAllNodes(cells).fetchSemanticsNodes().size
            compose.onAllNodes(hasTestTag(TestTags.REVIEW_THUMBNAIL), useUnmergedTree = true).fetchSemanticsNodes().size == shown
        }
    }

    private fun capture(name: String) {
        awaitThumbnails()
        reportingScreenshotFailure(name) { compose.onRoot().captureRoboImage(referencePath(name)) }
    }

    @Test
    fun review() {
        show(PhotoReview(samplePhotos(50).map(::ReviewPhoto), wanted = 50))
        capture("review")
    }

    @Test
    fun reviewWithAReplacement() {
        val photos = samplePhotos(50).mapIndexed { i, uri -> ReviewPhoto(uri, isNew = i == 1) }
        show(PhotoReview(photos, wanted = 50, canUndo = true))
        capture("review_replacement")
    }

    @Test
    fun reviewShortOfTheMinimum() {
        show(PhotoReview(samplePhotos(12).map(::ReviewPhoto), wanted = 50), canPickMore = true)
        capture("review_short")
    }

    @Test
    fun reviewWhileThePhotosAreDrawn() {
        show(PhotoReview(samplePhotos(12).map(::ReviewPhoto), wanted = 50, drawing = true))
        capture("review_drawing")
    }

    @Test
    fun aPhotoEnlarged() {
        show(PhotoReview(samplePhotos(50).map(::ReviewPhoto), wanted = 50))
        awaitThumbnails()
        compose.onNodeWithTag(TestTags.reviewPhoto(0)).performCustomAccessibilityActionWithLabel("Enlarge")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(TestTags.ENLARGED_IMAGE), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        reportingScreenshotFailure("review_enlarged") { compose.onRoot().captureRoboImage(referencePath("review_enlarged")) }
    }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR)
    fun reviewInFrench() {
        val photos = samplePhotos(50).mapIndexed { i, uri -> ReviewPhoto(uri, isNew = i == 1) }
        show(PhotoReview(photos, wanted = 50, canUndo = true))
        capture("review_fr")
    }

    @Test
    @Config(qualifiers = SCREENSHOT_QUALIFIERS_FR, fontScale = LARGE_FONT_SCALE)
    fun reviewWithLargeText() {
        show(PhotoReview(samplePhotos(50).map(::ReviewPhoto), wanted = 50))
        capture("review_large_text_fr")
    }

    /**
     * [count] fixed pictures, each its own colour with a pale disc at a different place, written to
     * the app's cache: a 4:3 landscape photo, so the thumbnails show their square crop.
     */
    private fun samplePhotos(count: Int): List<String> {
        val directory = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "review-photos")
        directory.mkdirs()
        val paint = Paint().apply { isAntiAlias = true }
        return (0 until count).map { i ->
            val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.HSVToColor(floatArrayOf((i * 137f) % 360f, 0.55f, 0.75f)))
            paint.color = Color.argb(200, 255, 255, 255)
            canvas.drawCircle(40f + (i * 29) % 80, 30f + (i * 17) % 60, 22f, paint)
            val file = File(directory, "photo-$i.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file.toURI().toString()
        }
    }
}
