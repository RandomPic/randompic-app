package com.randompic.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FailOpenClassifierTest {

    private val photo = PhotoInfo("p", "content://p", takenAtMs = null, modifiedAtMs = 0)

    @Test
    fun aFailureKeepsThePhotoAndIsReportedOnce() = runTest {
        val reported = mutableListOf<Throwable>()
        val classifier = FailOpenClassifier(PhotoClassifier { error("model missing") }, reported::add)

        repeat(3) { assertEquals(PhotoAnalysis(emptySet(), reliable = false), classifier.classify(photo)) }

        assertEquals(listOf("model missing"), reported.map { it.message })
        assertTrue(classifier.failed)
    }

    @Test
    fun aWorkingClassifierIsUntouched() = runTest {
        val found = PhotoAnalysis(setOf(PhotoCategory.SCREEN))
        val delegate = object : PhotoClassifier {
            override val categories = setOf(PhotoCategory.SCREEN)
            override val version = "model-2"
            override suspend fun classify(photo: PhotoInfo) = found
        }
        val classifier = FailOpenClassifier(delegate) { error("not called") }

        assertEquals(found, classifier.classify(photo))
        assertEquals(setOf(PhotoCategory.SCREEN), classifier.categories)
        assertEquals("model-2", classifier.version)
        assertFalse(classifier.failed)
    }

    @Test
    fun cancellingTheImportStillCancels() = runTest {
        val classifier = FailOpenClassifier(PhotoClassifier { throw CancellationException("left") }) { error("not a failure") }

        assertFailsWith<CancellationException> { classifier.classify(photo) }
    }

    @Test
    fun aFailureIsNotKeptByTheStoredCache() = runTest {
        val store = object : AnalysisStore {
            var text: String? = null
            override fun read() = text
            override fun write(text: String) { this.text = text }
            override fun delete() { text = null }
        }
        val cache = StoredAnalysisCache(store, "model-2")
        val classifier = FailOpenClassifier(PhotoClassifier { error("model missing") }) {}

        cache.put(photo, classifier.classify(photo))
        cache.save()

        assertEquals(null, StoredAnalysisCache(store, "model-2").get(photo))
    }
}
