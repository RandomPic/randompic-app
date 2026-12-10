package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageNetCategoriesTest {

    @Test
    fun aConfidentLabelGivesItsCategory() {
        assertEquals(setOf(PhotoCategory.DOCUMENT), ImageNetCategories.categoriesOf(mapOf("menu" to 0.8f, "plate" to 0.1f)))
        assertEquals(setOf(PhotoCategory.SCREEN), ImageNetCategories.categoriesOf(mapOf("web site" to 0.5f)))
    }

    @Test
    fun labelsOfOneCategoryAddUp() {
        assertEquals(
            setOf(PhotoCategory.SCREEN),
            ImageNetCategories.categoriesOf(mapOf("monitor" to 0.2f, "screen" to 0.15f, "golden retriever" to 0.6f))
        )
    }

    @Test
    fun anUnsureOrUnrelatedLabelGivesNothing() {
        assertEquals(emptySet(), ImageNetCategories.categoriesOf(mapOf("envelope" to 0.29f, "beagle" to 0.7f)))
        assertEquals(emptySet(), ImageNetCategories.categoriesOf(emptyMap()))
    }

    @Test
    fun onlyDocumentsAndScreensAreOffered() {
        // ImageNet has no whiteboard, receipt or generic document label: those are not promised.
        assertEquals(setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN), ImageNetCategories.categories)
    }

    @Test
    fun rawOutputsBecomeProbabilities() {
        val labels = listOf("background", "web site", "beagle")
        // Logits 0, 2 and 0 once dequantized: (byte - 10) * 0.5.
        val raw = byteArrayOf(10, 14, 10)

        val scores = ImageNetCategories.scoresFromQuantizedLogits(raw, scale = 0.5f, zeroPoint = 10, labels = labels)

        val e2 = kotlin.math.exp(2.0)
        assertEquals((e2 / (e2 + 2)).toFloat(), scores.getValue("web site"), 1e-6f)
        assertEquals(1f, scores.values.sum(), 1e-5f)
    }

    @Test
    fun anUnsignedByteAbove127IsReadAsSuch() {
        val scores = ImageNetCategories.scoresFromQuantizedLogits(byteArrayOf(200.toByte(), 0), 0.1f, 0, listOf("a", "b"))

        assertEquals(1f, scores.getValue("a"), 1e-6f)
    }
}
