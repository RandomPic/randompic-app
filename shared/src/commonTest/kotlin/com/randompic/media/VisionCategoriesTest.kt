package com.randompic.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Hand-written confidences, not Vision's output on real photos: those come with the checkpoint. */
class VisionCategoriesTest {

    @Test
    fun aConfidentLabelGivesItsCategory() {
        assertEquals(setOf(PhotoCategory.DOCUMENT), VisionCategories.categoriesOf(mapOf("receipt" to 0.8f, "food" to 0.3f)))
        assertEquals(setOf(PhotoCategory.SCREEN), VisionCategories.categoriesOf(mapOf("laptop" to 0.6f)))
        assertEquals(
            setOf(PhotoCategory.DOCUMENT, PhotoCategory.SCREEN),
            VisionCategories.categoriesOf(mapOf("whiteboard" to 0.7f, "television" to 0.5f))
        )
    }

    @Test
    fun theBestLabelDecidesNotTheirSum() {
        // Two unsure labels of one category do not add up, unlike ImageNet's probabilities.
        assertEquals(emptySet(), VisionCategories.categoriesOf(mapOf("computer" to 0.3f, "laptop" to 0.3f)))
    }

    @Test
    fun anUnsureOrUnrelatedLabelGivesNothing() {
        assertEquals(emptySet(), VisionCategories.categoriesOf(mapOf("document" to 0.49f, "dog" to 0.95f)))
        assertEquals(emptySet(), VisionCategories.categoriesOf(mapOf("phone" to 0.9f, "book" to 0.9f, "sign" to 0.9f)))
        assertEquals(emptySet(), VisionCategories.categoriesOf(emptyMap()))
    }

    @Test
    fun receiptsWhiteboardsAndPassportsAreDocuments() {
        listOf("receipt", "whiteboard", "chalkboard", "passport", "credit_card").forEach {
            assertEquals(PhotoCategory.DOCUMENT, VisionCategories.byLabel[it], it)
        }
    }

    @Test
    fun theSameCategoriesAsOnAndroid() {
        assertEquals(ImageNetCategories.categories, VisionCategories.categories)
    }

    @Test
    fun labelsAreSpelledAsVisionSpellsThem() {
        VisionCategories.byLabel.keys.forEach { assertTrue(Regex("[a-z]+(_[a-z]+)*").matches(it), it) }
    }

    @Test
    fun theVersionNamesTheRevisionTheThresholdAndEveryLabel() {
        val version = VisionCategories.version
        assertTrue(version.startsWith("vision-classify-r1@0.5:"), version)
        VisionCategories.byLabel.keys.forEach { assertTrue("$it=" in version, it) }
        assertTrue('\t' !in version && '\n' !in version, "the stored analyses keep it on one line")
        assertNotEquals(ImageNetCategories.categories.toString(), version)
    }
}
