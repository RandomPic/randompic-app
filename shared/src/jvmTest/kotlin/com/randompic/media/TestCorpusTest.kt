package com.randompic.media

import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Keeps the test photo corpus of `testdata/photos/` (issue #77) consistent: every image is
 * described in `expected.json` and licensed in `LICENSES.md`, and nothing is described or
 * licensed that is not there. The images are drawn by `scripts/generate-test-corpus.py`.
 */
class TestCorpusTest {

    private val dir: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, CORPUS_DIR) }
        .firstOrNull { it.isDirectory }
        ?: fail("$CORPUS_DIR not found above ${File("").absolutePath}")

    private val images = dir.listFiles { file -> file.isFile && file.extension.lowercase() in IMAGE_EXTENSIONS }
        .orEmpty().associateBy { it.name }

    private val photos: List<JsonObject> =
        Json.parseToJsonElement(File(dir, "expected.json").readText()).jsonObject.getValue("photos")
            .jsonArray.map { it.jsonObject }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.flag(key: String) = getValue(key).jsonPrimitive.boolean

    @Test
    fun everyImageIsInTheManifestAndEveryEntryHasItsImage() {
        val described = photos.map { it.text("file") }
        assertEquals(described.size, described.toSet().size, "a file is described twice")
        assertEquals(images.keys.sorted(), described.sorted())
        assertTrue(dir.listFiles().orEmpty().all { it.name in images || it.name in OTHER_FILES },
            "unexpected file in $CORPUS_DIR: ${dir.list()?.toList()}")
    }

    @Test
    fun everyImageIsLicensedAndEveryLicenceLineHasItsImage() {
        val rows = File(dir, "LICENSES.md").readLines().filter { it.startsWith("| `") }
        val licensed = rows.map { it.substringAfter("| `").substringBefore("`") }
        assertEquals(images.keys.sorted(), licensed.sorted())
        rows.forEach { row ->
            assertTrue(row.trimEnd().endsWith("| CC0 1.0 |"), "only CC0 images belong here: $row")
        }
    }

    @Test
    fun theCorpusHasTheSizeAndTheVarietyTheTestsNeed() {
        assertTrue(images.size in 60..120, "${images.size} images, 60 to 120 expected")
        val bytes = images.values.sumOf { it.length() }
        assertTrue(bytes < 15_000_000, "the corpus weighs $bytes bytes, 15 MB at most")
        val categories = photos.map { it.text("category") }.toSet()
        assertTrue(categories.containsAll(REQUIRED_CATEGORIES), "missing: ${REQUIRED_CATEGORIES - categories}")
        assertTrue(photos.any { it.flag("gps") }, "a photo with GPS tags is needed for the EXIF removal tests")
        assertTrue(photos.any { it.text("album") == "Screenshots" })
        val extensions = images.keys.map { it.substringAfterLast('.') }.toSet()
        assertTrue(extensions.containsAll(setOf("jpg", "png", "heic")), "formats: $extensions")
    }

    @Test
    fun eachEntryHasAnAlbumAUtcDateAndTheExifItClaims() {
        photos.forEach { photo ->
            val name = photo.text("file")
            assertTrue(photo.text("album").isNotBlank(), "$name has no album")
            Instant.parse(photo.text("takenAt"))
            val hasExif = images.getValue(name).readBytes().containsExifHeader()
            assertEquals(photo.flag("exif"), hasExif, "$name: EXIF presence")
            if (photo.flag("gps")) assertTrue(photo.flag("exif"), "$name has GPS tags without EXIF")
        }
    }

    /** JPEG and HEIC files carry their EXIF block after the "Exif\0\0" header. */
    private fun ByteArray.containsExifHeader(): Boolean {
        val header = "Exif".toByteArray() + byteArrayOf(0, 0)
        return (0..size - header.size).any { start -> header.indices.all { this[start + it] == header[it] } }
    }

    private companion object {
        const val CORPUS_DIR = "testdata/photos"
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "heic")
        val OTHER_FILES = setOf("expected.json", "LICENSES.md", "README.md")
        val REQUIRED_CATEGORIES = setOf(
            "document", "receipt", "whiteboard", "painting", "screenshot", "portrait", "group",
            "landscape", "food", "animal", "blurry", "dark",
        )
    }
}
