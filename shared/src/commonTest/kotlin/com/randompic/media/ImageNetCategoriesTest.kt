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
}
