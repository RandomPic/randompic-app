package com.randompic.android.media

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.os.Build
import android.provider.MediaStore
import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource
import com.randompic.media.PhotoInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The player's gallery through MediaStore (decision D1), fully or partly shared: with limited
 * access, MediaStore itself returns only the photos the player chose. Reads the free columns the
 * filters need (date, folder, screenshot), never the pixels.
 */
class MediaStoreSource(
    private val resolver: ContentResolver,
    override val access: MediaAccess,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : MediaSource {

    init {
        require(access != MediaAccess.PICKER) { "without gallery access, use PickerSource" }
    }

    override suspend fun listPhotos(): List<PhotoInfo> = withContext(dispatcher) {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cursor = resolver.query(collection, projection(), null, null, null) ?: return@withContext emptyList()
        cursor.use { c -> readRows(c).map { it.toPhotoInfo(ContentUris.withAppendedId(collection, it.id).toString()) } }
    }

    // RELATIVE_PATH is a constant copied at build time, and only asked for from Android 10.
    @SuppressLint("InlinedApi")
    internal fun projection(): Array<String> = buildList {
        add(MediaStore.Images.ImageColumns._ID)
        add(MediaStore.Images.ImageColumns.DATE_TAKEN)
        add(MediaStore.Images.ImageColumns.DATE_MODIFIED)
        add(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
        if (sdkInt >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.RELATIVE_PATH)
    }.toTypedArray()

    @SuppressLint("InlinedApi")
    private fun readRows(c: Cursor): List<GalleryRow> {
        val id = c.getColumnIndexOrThrow(MediaStore.Images.ImageColumns._ID)
        val taken = c.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.DATE_TAKEN)
        val modified = c.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.DATE_MODIFIED)
        val bucket = c.getColumnIndexOrThrow(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
        val path = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        val rows = ArrayList<GalleryRow>(c.count.coerceAtLeast(0))
        while (c.moveToNext()) {
            rows += GalleryRow(
                id = c.getLong(id),
                takenAtMs = if (c.isNull(taken)) null else c.getLong(taken),
                modifiedAtSec = if (c.isNull(modified)) 0 else c.getLong(modified),
                bucket = if (c.isNull(bucket)) null else c.getString(bucket),
                relativePath = if (path < 0 || c.isNull(path)) null else c.getString(path)
            )
        }
        return rows
    }
}

/** One MediaStore row, as read: DATE_TAKEN in milliseconds, DATE_MODIFIED in seconds. */
internal data class GalleryRow(
    val id: Long,
    val takenAtMs: Long?,
    val modifiedAtSec: Long,
    val bucket: String?,
    val relativePath: String?
) {
    fun toPhotoInfo(uri: String) = PhotoInfo(
        id = id.toString(),
        uri = uri,
        // Some apps write 0 when they do not know the date.
        takenAtMs = takenAtMs?.takeIf { it > 0 },
        modifiedAtMs = modifiedAtSec * 1_000,
        album = bucket,
        isScreenshot = isScreenshot()
    )

    /** Android saves screenshots in a "Screenshots" folder (Pictures/ or DCIM/ by maker). */
    private fun isScreenshot(): Boolean =
        bucket.equals(SCREENSHOTS, ignoreCase = true) ||
            relativePath?.split('/')?.any { it.equals(SCREENSHOTS, ignoreCase = true) } == true

    private companion object {
        const val SCREENSHOTS = "Screenshots"
    }
}
