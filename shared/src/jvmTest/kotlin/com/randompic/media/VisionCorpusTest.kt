package com.randompic.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What the iPhone's sorting leaves out of the test photos (issue #228), from Vision's own answers:
 * `testdata/vision/mac-answers.json`, recorded on a Mac by `scripts/vision-report.swift`, as Vision
 * does not work in the iOS simulator. Changing a label or the threshold shows here what it costs.
 */
class VisionCorpusTest {

    private val testdata: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "testdata") }
        .firstOrNull { File(it, "vision/mac-answers.json").isFile }
        ?: fail("testdata/vision/mac-answers.json not found above ${File("").absolutePath}")

    private fun json(path: String): JsonObject = Json.parseToJsonElement(File(testdata, path).readText()).jsonObject

    private val recorded = json("vision/mac-answers.json")

    /** Test photo -> Vision's confidence by label. */
    private val answers: Map<String, Map<String, Float>> = recorded.getValue("photos").jsonObject
        .mapValues { (_, labels) -> labels.jsonObject.mapValues { it.value.jsonPrimitive.float } }

    /** Test photo -> what it shows, from the corpus's manifest. */
    private val shown: Map<String, String> = json("photos/expected.json").getValue("photos").jsonArray
        .map { it.jsonObject }
        .associate { it.getValue("file").jsonPrimitive.content to it.getValue("category").jsonPrimitive.content }

    @Test
    fun theAnswersAreThoseOfTheAppsRequestOnEveryTestPhoto() {
        assertEquals(VisionCategories.REVISION, recorded.getValue("revision").jsonPrimitive.int)
        assertEquals(shown.keys, answers.keys, "record them again: scripts/vision-report.swift")
    }

    @Test
    fun documentsAndScreensAreLeftOutAndNothingElse() {
        val leftOut = answers.filterValues { VisionCategories.categoriesOf(it).isNotEmpty() }.keys
        val unwanted = shown.filterValues { it in setOf("document", "receipt", "whiteboard", "screenshot") }.keys

        assertEquals(emptySet(), leftOut - unwanted, "photos to keep, left out")
        assertEquals(
            setOf("document-02.jpg", "document-03.jpg", "document-05.jpg", "document-08.jpg", "screenshot-01.png"),
            unwanted - leftOut,
            "the 5 of ${unwanted.size} that Vision is not sure enough of"
        )
    }
}
