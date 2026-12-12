package com.randompic.app

import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoInfo
import com.randompic.media.VisionCategories
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The bridge from the app's Vision classifier to the shared one (issue #49). */
class IosClassifierTest {

    private val photo = PhotoInfo(id = "1", uri = "photos-asset:1", takenAtMs = 1L, modifiedAtMs = 1L)

    /** Answers what Vision would, from hand-written confidences, and records what it was asked. */
    private class Recorded(private val confidences: Map<String, Float>?) : SwiftPhotoClassifier {
        val asked = mutableListOf<Pair<String, Set<String>>>()

        override fun classify(uri: String, labels: Set<String>, onClassified: (Map<String, Float>?) -> Unit) {
            asked += uri to labels
            onClassified(confidences)
        }
    }

    @Test
    fun visionsLabelsBecomeTheSharedCategories() = runTest {
        val vision = Recorded(mapOf("receipt" to 0.9f, "document" to 0.8f, "food" to 0.4f))
        val classifier = iosVisionClassifier(vision)

        assertEquals(setOf(PhotoCategory.DOCUMENT), classifier.classify(photo).categories)
        assertEquals(listOf("photos-asset:1" to VisionCategories.byLabel.keys), vision.asked)
    }

    @Test
    fun itOffersTheCategoriesOfAndroidAndNamesItsVersion() {
        val classifier = iosVisionClassifier(Recorded(emptyMap()))

        assertEquals(setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN), classifier.categories)
        assertEquals(VisionCategories.version, classifier.version)
    }

    @Test
    fun aPhotoVisionCannotLookAtFailsSoThatItIsKept() = runTest {
        // The controller's fail-open wrapper turns this into "kept, and the player told once".
        assertFailsWith<IllegalStateException> { iosVisionClassifier(Recorded(null)).classify(photo) }
    }

    @Test
    fun swiftCanCheckTheMapping() {
        assertEquals(listOf("document", "screen"), visionCategoryNames(mapOf("printed_page" to 0.7f, "laptop" to 0.9f)))
        assertEquals(emptyList(), visionCategoryNames(mapOf("laptop" to 0.2f)))
    }
}
