package com.randompic.android.media

import com.randompic.media.PhotoCategory
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClassifierReportTest {

    private fun photo(file: String, corpus: String, vararg scores: Pair<String, Float>, failure: String? = null) =
        CorpusResult(file, corpus, scores.toMap(), durationMs = 10, failure = failure)

    private val results = listOf(
        photo("doc", "document", "binder" to 0.2f, "envelope" to 0.2f),
        photo("receipt", "receipt", "binder" to 0.1f),
        photo("board", "whiteboard", "wall clock" to 0.9f),
        photo("shot", "screenshot", "web site" to 0.95f),
        photo("hill", "landscape", "web site" to 0.5f, "alp" to 0.4f),
        photo("painting", "painting", "binder" to 0.35f),
        photo("photo.heic", "landscape", failure = "IllegalStateException")
    )

    @Test
    fun precisionAndRecallCountTheCategoriesTheLabelsAddUpTo() {
        val atCurrent = ClassifierReport.scores(results, 0.3f).associateBy { it.category }

        // doc (0.2 + 0.2) and painting are found as documents; receipt and board are missed.
        assertEquals(CategoryScore(PhotoCategory.DOCUMENT, found = 2, truePositives = 1, expected = 3), atCurrent[PhotoCategory.DOCUMENT])
        assertEquals(0.5, atCurrent.getValue(PhotoCategory.DOCUMENT).precision)
        assertEquals(1.0 / 3, atCurrent.getValue(PhotoCategory.DOCUMENT).recall)
        // The hill is a screen to the model: one wrong photo out of two.
        assertEquals(CategoryScore(PhotoCategory.SCREEN, found = 2, truePositives = 1, expected = 1), atCurrent[PhotoCategory.SCREEN])
    }

    @Test
    fun aHigherThresholdFindsLess() {
        val strict = ClassifierReport.scores(results, 0.6f).associateBy { it.category }

        assertEquals(CategoryScore(PhotoCategory.SCREEN, found = 1, truePositives = 1, expected = 1), strict[PhotoCategory.SCREEN])
        assertEquals(CategoryScore(PhotoCategory.DOCUMENT, found = 0, truePositives = 0, expected = 3), strict[PhotoCategory.DOCUMENT])
        assertNull(strict.getValue(PhotoCategory.DOCUMENT).precision, "nothing found: no precision")
        assertEquals(0.0, strict.getValue(PhotoCategory.DOCUMENT).recall)
    }

    @Test
    fun aFailedPhotoIsKeptAndCountedAsAFailure() {
        val failed = results.last()

        assertEquals(emptySet(), failed.found(0.1f))
        val report = ClassifierReport.markdown(results, "test device")
        assertTrue("failures: 1" in report, report)
        assertTrue("| photo.heic | landscape |  |  |  | IllegalStateException | 10 |" in report, report)
    }

    @Test
    fun theReportListsEveryThresholdAndEveryPhoto() {
        val report = ClassifierReport.markdown(results, "test device")

        assertTrue("| 0.3 | document | 2 | 1 | 3 | 50 % | 33 % |" in report, report)
        assertTrue("| 0.6 | document | 0 | 0 | 3 | - | 0 % |" in report, report)
        assertTrue("| shot | screenshot | screen | screen | screen=0.95 | web site 0.95 | 10 |" in report, report)
        assertEquals(ClassifierReport.thresholds.size * 2, report.lines().count { Regex("""^\| 0\.\d \|""").containsMatchIn(it) })
    }

    @Test
    fun theJsonEscapesTextAndKeepsFailures() {
        val json = ClassifierReport.json(listOf(photo("a \"quoted\" name.jpg", "food", "plate" to 0.5f)) + results.last(), "Pixel \\ 6")

        assertTrue(json.startsWith("{\"device\":\"Pixel \\\\ 6\",\"threshold\":0.3,"), json)
        assertTrue("\"file\":\"a \\\"quoted\\\" name.jpg\"" in json, json)
        assertTrue("\"topLabels\":[{\"label\":\"plate\",\"score\":0.5}]" in json, json)
        assertTrue("\"failure\":\"IllegalStateException\"" in json, json)
    }
}
