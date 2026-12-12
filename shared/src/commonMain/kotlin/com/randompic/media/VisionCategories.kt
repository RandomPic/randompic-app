package com.randompic.media

/**
 * From the labels of Apple's Vision classifier (`VNClassifyImageRequest`, revision [REVISION]),
 * which the iOS app runs on the iPhone (issue #49), to the categories a player can leave out.
 *
 * The categories are Android's ([ImageNetCategories]): documents and screens, so that the filter
 * settings read the same on both phones. Vision knows receipts, whiteboards and passports, which
 * Android's model does not: here they count as documents.
 */
object VisionCategories {

    /** The classifier's revision: pinned, so that an iOS update does not change what is found. */
    const val REVISION: Int = 1

    /**
     * Vision label -> category, the labels exactly as Vision spells them. Left out on purpose:
     * `phone` (mirror selfies), `book`, `newspaper`, `magazine`, `map` and `sign` (photos of
     * people reading, or of a street), `consumer_electronics` (any gadget).
     */
    val byLabel: Map<String, PhotoCategory> = buildMap {
        listOf(
            "document", "printed_page", "handwriting", "receipt", "envelope", "sticky_note",
            "whiteboard", "chalkboard", "diagram", "chart", "passport", "credit_card"
        ).forEach { put(it, PhotoCategory.DOCUMENT) }
        listOf("screenshot", "computer", "computer_monitor", "laptop", "television")
            .forEach { put(it, PhotoCategory.SCREEN) }
    }

    /** The categories these labels can find. */
    val categories: Set<PhotoCategory> = byLabel.values.toSet()

    /**
     * The categories of a photo, from Vision's [confidences] by label (0 to 1). Unlike a softmax,
     * Vision scores a label and its parent each on its own (`receipt` and `document` both high), so
     * a category is found when one of its labels reaches [minConfidence], not their sum.
     */
    fun categoriesOf(confidences: Map<String, Float>, minConfidence: Float = DEFAULT_MIN_CONFIDENCE): Set<PhotoCategory> =
        confidences.entries
            .filter { (_, confidence) -> confidence >= minConfidence }
            .mapNotNullTo(HashSet()) { (label, _) -> byLabel[label] }

    /**
     * A starting point, to check on real photos at the checkpoint: a document kept costs a round,
     * a photo wrongly left out costs nothing the player sees.
     */
    const val DEFAULT_MIN_CONFIDENCE: Float = 0.5f

    /**
     * Names the classifier, its threshold and its labels ([PhotoClassifier.version]): changing any
     * of them analyzes the library again.
     */
    val version: String =
        "vision-classify-r$REVISION@$DEFAULT_MIN_CONFIDENCE:" +
            byLabel.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value.name}" }
}
