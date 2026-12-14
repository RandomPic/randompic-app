package com.randompic.android.store

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The texts of the Google Play and App Store listings in `store/` (issue #54): every field of
 * every language is there and fits its store's limit, and none says what a store refuses. The
 * consoles cut or refuse a text that is too long only when it is uploaded, far from this repo.
 */
class StoreListingTest {

    private val store = File("../store")

    private fun text(path: String): String {
        val file = File(store, path)
        assertTrue("$path is missing", file.isFile)
        return file.readText().trimEnd('\n')
    }

    private fun length(text: String) = text.codePointCount(0, text.length)

    @Test
    fun everyFieldOfEveryLanguageFitsItsStore() {
        val problems = mutableListOf<String>()
        for (language in LANGUAGES) {
            for ((store, fields) in LIMITS) {
                for ((field, limit) in fields) {
                    val path = "$store/$language/$field.txt"
                    val text = text(path)
                    if (text.isBlank()) problems += "$path is empty"
                    if (length(text) > limit) problems += "$path: ${length(text)} characters, $limit at most"
                    if (text != text.trim()) problems += "$path starts or ends with spaces"
                }
            }
        }
        assertEquals("", problems.joinToString("\n"))
    }

    @Test
    fun appStoreKeywordsAreSeparateWordsThatTheNameAndSubtitleDoNotHoldAlready() {
        for (language in LANGUAGES) {
            val path = "app-store/$language/keywords.txt"
            val keywords = text(path)
            // Apple counts the field in bytes for some scripts: 100 bytes holds in every case.
            assertTrue("$path: ${keywords.toByteArray().size} bytes", keywords.toByteArray().size <= 100)
            val words = keywords.split(",")
            assertTrue("$path has an empty keyword or spaces around a comma", words.all { it.isNotBlank() && it == it.trim() })
            assertEquals("$path repeats a keyword", words.size, words.map { it.lowercase() }.toSet().size)
            // The store already searches the name and the subtitle: a keyword they hold wastes room.
            val shown = (text("app-store/$language/name.txt") + " " + text("app-store/$language/subtitle.txt"))
                .lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }.toSet()
            val repeated = words.filter { it.lowercase() in shown }
            assertTrue("$path repeats the name or the subtitle: $repeated", repeated.isEmpty())
        }
    }

    @Test
    fun noListingNamesAnotherPlatformOrAnotherApp() {
        val problems = mutableListOf<String>()
        for (language in LANGUAGES) {
            for ((store, fields) in LIMITS) {
                // App Store review guideline 2.3.10: no other mobile platform in the metadata.
                val forbidden = FORBIDDEN_EVERYWHERE + if (store == "app-store") OTHER_THAN_APPLE else OTHER_THAN_GOOGLE
                for (field in fields.keys) {
                    val path = "$store/$language/$field.txt"
                    val text = text(path)
                    forbidden.filter { Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }
                        .forEach { problems += "$path names $it" }
                }
            }
        }
        assertEquals("", problems.joinToString("\n"))
    }

    @Test
    fun bothStoresTellTheSameStoryInEachLanguage() {
        for (language in LANGUAGES) {
            assertEquals(text("play/$language/full_description.txt"), text("app-store/$language/description.txt"))
            assertEquals(text("play/$language/title.txt"), text("app-store/$language/name.txt"))
        }
    }

    private companion object {
        val LANGUAGES = listOf("fr-FR", "en-US")

        /** Limits in characters, from the Play Console and App Store Connect help pages. */
        val LIMITS = mapOf(
            "play" to mapOf("title" to 30, "short_description" to 80, "full_description" to 4000),
            "app-store" to mapOf(
                "name" to 30,
                "subtitle" to 30,
                "promotional_text" to 170,
                "description" to 4000,
                "keywords" to 100,
            ),
        )

        /** Other apps of the same kind: their names are their owners' trademarks. */
        val FORBIDDEN_EVERYWHERE = listOf("Photo Roulette", "PhotoRoulette")
        val OTHER_THAN_APPLE = listOf("Android", "Google", "Play Store", "Samsung")
        val OTHER_THAN_GOOGLE = listOf("iPhone", "iOS", "Apple", "App Store")
    }
}
