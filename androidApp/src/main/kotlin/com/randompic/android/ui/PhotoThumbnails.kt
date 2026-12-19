package com.randompic.android.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import com.randompic.android.media.orientationTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The thumbnails of the photo review (issue #206), kept in memory while the review is open so a
 * photo scrolled back into view shows at once. Never written to disk: nothing of the review stays
 * once the app is closed (decision D1).
 */
internal class ThumbnailCache(private val sidePx: Int, maxBytes: Int) {
    private val bitmaps = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    operator fun get(uri: String): Bitmap? = bitmaps.get(uri)

    /** The thumbnail of [uri], read off the main thread the first time. */
    suspend fun load(context: Context, uri: String): Bitmap? =
        bitmaps.get(uri) ?: withContext(Dispatchers.IO) { loadThumbnail(context, uri, sidePx) }?.also { bitmaps.put(uri, it) }
}

/**
 * A thumbnail of the photo at [uri], about [sidePx] on its shortest side. A gallery photo comes from
 * the system's own thumbnails (Android 10+), already upright; any other photo is decoded here.
 */
internal fun loadThumbnail(context: Context, uri: String, sidePx: Int): Bitmap? {
    val parsed = Uri.parse(uri)
    if (parsed.scheme == ContentResolver.SCHEME_CONTENT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching { context.contentResolver.loadThumbnail(parsed, Size(sidePx, sidePx), null) }.getOrNull()?.let { return it }
    }
    return decodeUpright(context, uri, sidePx)
}

/** The photo at [uri] as [decodeSampled] reads it, turned upright from its EXIF orientation. */
internal fun decodeUpright(context: Context, uri: String, maxSide: Int): Bitmap? {
    val bitmap = decodeSampled(context, uri, maxSide) ?: return null
    val orientation = runCatching {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
    val (degrees, mirror) = orientationTransform(orientation) ?: return bitmap
    val matrix = Matrix().apply {
        if (mirror) postScale(-1f, 1f)
        if (degrees != 0f) postRotate(degrees)
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}
