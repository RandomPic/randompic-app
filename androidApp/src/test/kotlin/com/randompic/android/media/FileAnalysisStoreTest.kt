package com.randompic.android.media

import com.randompic.media.PhotoAnalysis
import com.randompic.media.PhotoCategory
import com.randompic.media.PhotoInfo
import com.randompic.media.StoredAnalysisCache
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The private file that keeps the photo analyses between launches (issue #37). */
class FileAnalysisStoreTest {

    private val dir: File = Files.createTempDirectory("analysis").toFile()
    private val file = File(dir, "no_backup/photo-analysis.txt")

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun aMissingFileReadsAsNone() {
        assertNull(FileAnalysisStore(file).read())
    }

    @Test
    fun whatIsWrittenIsReadBackAndReplacedWhole() {
        val store = FileAnalysisStore(file)
        store.write("first\nversion")
        store.write("second")

        assertEquals("second", FileAnalysisStore(file).read())
        assertFalse(File(file.path + ".tmp").exists(), "no temporary file left behind")
    }

    @Test
    fun deletingRemovesTheFile() {
        val store = FileAnalysisStore(file)
        store.write("cache")

        store.delete()

        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test
    fun aCacheSurvivesARelaunchThroughTheFile() {
        val photo = PhotoInfo(id = "42", uri = "content://media/42", takenAtMs = null, modifiedAtMs = 7L)
        val document = PhotoAnalysis(setOf(PhotoCategory.DOCUMENT))
        StoredAnalysisCache(FileAnalysisStore(file), "v1").apply {
            put(photo, document)
            save()
        }

        assertEquals(document, StoredAnalysisCache(FileAnalysisStore(file), "v1").get(photo))
    }
}
