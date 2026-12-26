package com.randompic.android.report

import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The private file of the one report that waits for a network (issue #53). */
class FilePendingReportStoreTest {

    private val dir: File = Files.createTempDirectory("report").toFile()
    private val file = File(dir, "no_backup/pending-bug-report.json")
    private val store = FilePendingReportStore(file)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun nothingWaitsAtFirst() = assertNull(store.read())

    @Test
    fun theNewestReportReplacesTheOneBefore() {
        store.write("first")
        store.write("été")
        assertEquals("été", FilePendingReportStore(file).read())
    }

    @Test
    fun deletingLeavesNothing() {
        store.write("report")
        store.delete()
        assertNull(store.read())
        assertFalse(file.exists())
    }

    @Test
    fun aFileThatCannotBeWrittenIsNoReport() {
        // A folder in its place: neither writing nor reading may stop the app.
        file.mkdirs()
        store.write("report")
        assertNull(store.read())
    }
}
