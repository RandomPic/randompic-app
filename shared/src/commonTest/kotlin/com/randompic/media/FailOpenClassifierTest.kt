package com.randompic.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FailOpenClassifierTest {

    private val photo = PhotoInfo("p", "content://p", takenAtMs = null, modifiedAtMs = 0)

    @Test
    fun aFailureKeepsThePhotoAndIsReportedOnce() = runTest {
        val reported = mutableListOf<Throwable>()
        val classifier = FailOpenClassifier(PhotoClassifier { error("model missing") }, reported::add)

        repeat(3) { assertEquals(PhotoAnalysis(emptySet()), classifier.classify(photo)) }

        assertEquals(listOf("model missing"), reported.map { it.message })
    }

    @Test
    fun aWorkingClassifierIsUntouched() = runTest {
        val found = PhotoAnalysis(setOf(PhotoCategory.SCREEN))
        val delegate = object : PhotoClassifier {
            override val categories = setOf(PhotoCategory.SCREEN)
            override suspend fun classify(photo: PhotoInfo) = found
        }
        val classifier = FailOpenClassifier(delegate) { error("not called") }

        assertEquals(found, classifier.classify(photo))
        assertEquals(setOf(PhotoCategory.SCREEN), classifier.categories)
    }

    @Test
    fun cancellingTheImportStillCancels() = runTest {
        val classifier = FailOpenClassifier(PhotoClassifier { throw CancellationException("left") }) { error("not a failure") }

        assertFailsWith<CancellationException> { classifier.classify(photo) }
    }
}
