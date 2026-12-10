package com.randompic.media

/**
 * From the labels of an ImageNet classifier (the open model the apps embed, issue #36) to the
 * categories a player can leave out. ImageNet's 1,000 labels have no whiteboard, no receipt and
 * no generic "document": only the labels below stand for a category, and only those categories
 * are offered ([categories]).
 */
object ImageNetCategories {

    /** ImageNet label -> category, the labels exactly as the model's label file spells them. */
    val byLabel: Map<String, PhotoCategory> = buildMap {
        listOf("envelope", "menu", "book jacket", "comic book", "crossword puzzle", "binder")
            .forEach { put(it, PhotoCategory.DOCUMENT) }
        listOf("web site", "monitor", "screen", "television", "laptop", "notebook", "desktop computer", "hand-held computer")
            .forEach { put(it, PhotoCategory.SCREEN) }
    }

    /** The categories these labels can find. */
    val categories: Set<PhotoCategory> = byLabel.values.toSet()

    /**
     * The categories of a photo, from the model's [scores] by label (0 to 1). A category is found
     * when its labels together reach [minScore]: "monitor" and "screen" often share the same photo.
     */
    fun categoriesOf(scores: Map<String, Float>, minScore: Float = DEFAULT_MIN_SCORE): Set<PhotoCategory> =
        scores.entries
            .mapNotNull { (label, score) -> byLabel[label]?.let { it to score } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.sum() >= minScore }
            .keys

    /** Low enough to catch a document the model is unsure of: a kept document costs a round, not more. */
    const val DEFAULT_MIN_SCORE: Float = 0.3f
}
