package com.randompic.android.media

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.randompic.media.MediaAccess
import com.randompic.media.PhotoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The gallery source against a fake MediaStore provider: rows in, [PhotoInfo] out. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MediaStoreSourceTest {

    /** Answers like MediaStore: only the columns asked for, in the order asked. */
    class FakeMediaStore : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            queries += uri to projection!!.toList()
            val cursor = MatrixCursor(projection)
            rows.forEach { row -> cursor.addRow(projection.map { row[it] }) }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

        companion object {
            val rows = mutableListOf<Map<String, Any?>>()
            val queries = mutableListOf<Pair<Uri, List<String>>>()
        }
    }

    private val resolver get() = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver

    @Before
    fun setUp() {
        FakeMediaStore.rows.clear()
        FakeMediaStore.queries.clear()
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    }

    @Test
    fun aCameraPhotoKeepsItsDateFolderAndModification() = runTest {
        FakeMediaStore.rows += row(id = 42, taken = 1_700_000_000_000, modifiedSec = 1_700_000_100, bucket = "Camera", path = "DCIM/Camera/")

        val photo = source().listPhotos().single()

        assertEquals("42", photo.id)
        assertEquals("content://media/external/images/media/42", photo.uri)
        assertEquals(1_700_000_000_000, photo.takenAtMs)
        assertEquals(1_700_000_100_000, photo.modifiedAtMs, "MediaStore counts seconds")
        assertEquals("Camera", photo.album)
        assertFalse(photo.isScreenshot)
        assertEquals(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, FakeMediaStore.queries.single().first)
    }

    @Test
    fun screenshotsAreRecognizedByTheirFolder() = runTest {
        FakeMediaStore.rows += row(id = 1, bucket = "Screenshots", path = "Pictures/Screenshots/")
        FakeMediaStore.rows += row(id = 2, bucket = "screenshots", path = null)
        FakeMediaStore.rows += row(id = 3, bucket = null, path = "DCIM/Screenshots/")
        FakeMediaStore.rows += row(id = 4, bucket = "Screenshots of cats", path = "Pictures/Screenshots of cats/")

        val shots = source().listPhotos().associate { it.id to it.isScreenshot }

        assertEquals(mapOf("1" to true, "2" to true, "3" to true, "4" to false), shots)
    }

    @Test
    fun anUnknownOrZeroDateTakenIsNull() = runTest {
        FakeMediaStore.rows += row(id = 1, taken = null)
        FakeMediaStore.rows += row(id = 2, taken = 0)

        assertEquals(listOf<Long?>(null, null), source().listPhotos().map { it.takenAtMs })
    }

    @Test
    fun beforeAndroid10TheFolderPathIsNotAskedFor() = runTest {
        FakeMediaStore.rows += row(id = 7, bucket = "Screenshots", path = "ignored")

        val photo = source(sdkInt = 28).listPhotos().single()

        assertFalse(MediaStore.MediaColumns.RELATIVE_PATH in FakeMediaStore.queries.single().second)
        assertTrue(photo.isScreenshot, "the bucket name is enough")
    }

    @Test
    fun anEmptyGalleryListsNothing() = runTest {
        assertEquals(emptyList<PhotoInfo>(), source().listPhotos())
    }

    @Test
    fun limitedAccessIsReportedAsSuch() = runTest {
        assertEquals(MediaAccess.LIMITED, source(access = MediaAccess.LIMITED).access)
        assertFailsWith<IllegalArgumentException> { source(access = MediaAccess.PICKER) }
    }

    private fun source(access: MediaAccess = MediaAccess.FULL, sdkInt: Int = 36) =
        MediaStoreSource(resolver, access, sdkInt, Dispatchers.Unconfined)

    private fun row(
        id: Long,
        taken: Long? = 1_000,
        modifiedSec: Long = 1,
        bucket: String? = "Camera",
        path: String? = "DCIM/Camera/"
    ): Map<String, Any?> = mapOf(
        MediaStore.Images.ImageColumns._ID to id,
        MediaStore.Images.ImageColumns.DATE_TAKEN to taken,
        MediaStore.Images.ImageColumns.DATE_MODIFIED to modifiedSec,
        MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME to bucket,
        MediaStore.MediaColumns.RELATIVE_PATH to path
    )
}
