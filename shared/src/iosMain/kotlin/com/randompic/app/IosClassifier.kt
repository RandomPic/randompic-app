package com.randompic.app

import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoClassifier
import com.randompic.media.PhotoInfo
import com.randompic.media.VisionCategories
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

// What the iOS app needs to leave out documents and screens (issue #49, decision D1): Apple's
// Vision classifier, run by Swift on the iPhone, its labels read by the shared mapping.

/**
 * Vision as the app runs it. Swift cannot implement a Kotlin `suspend` function, hence this
 * callback: call [onClassified] once, from any thread, with Vision's confidence for each label of
 * [labels] it found in the photo at [uri], or with null when it could not look at the photo.
 */
interface SwiftPhotoClassifier {
    fun classify(uri: String, labels: Set<String>, onClassified: (Map<String, Float>?) -> Unit)
}

private class VisionPhotoClassifier(private val swift: SwiftPhotoClassifier) : PhotoClassifier {
    override val categories: Set<PhotoCategory> = VisionCategories.categories

    override val version: String = VisionCategories.version

    override suspend fun classify(photo: PhotoInfo): PhotoAnalysis {
        val confidences = suspendCancellableCoroutine { call ->
            swift.classify(photo.uri, VisionCategories.byLabel.keys) { found -> if (call.isActive) call.resume(found) }
        }
        // Thrown to the controller's fail-open wrapper: the photo is kept and the player told once.
        checkNotNull(confidences) { "Vision could not look at a photo" }
        return PhotoAnalysis(VisionCategories.categoriesOf(confidences))
    }
}

/** The classifier the controller sorts the library with, over the app's [SwiftPhotoClassifier]. */
fun iosVisionClassifier(swift: SwiftPhotoClassifier): PhotoClassifier = VisionPhotoClassifier(swift)

/** The categories of a photo for Vision's [confidences]: what the tests check the mapping with. */
fun visionCategoryNames(confidences: Map<String, Float>): List<String> =
    VisionCategories.categoriesOf(confidences).map { it.name }.sorted()

/** Vision's revision the app asks for, so that an iOS update does not change what is found. */
val VISION_REVISION: Int get() = VisionCategories.REVISION

/** The labels the categories read: Vision must know each of them (the app's tests check). */
val VISION_LABELS: Set<String> get() = VisionCategories.byLabel.keys
