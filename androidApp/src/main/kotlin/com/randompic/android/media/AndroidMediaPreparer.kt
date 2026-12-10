package com.randompic.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import com.randompic.media.MediaPreparer
import com.randompic.media.PREPARED_JPEG_QUALITY
import com.randompic.media.PREPARED_MAX_SIDE_PX
import com.randompic.media.preparedSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Prepared photos live in the app's private cache, never in shared storage. */
private const val PREPARED_MEDIA_DIR = "prepared_media"

private const val TAG = "MediaPreparer"

/**
 * [MediaPreparer] over Android's codecs (audit S5). The photo is decoded with a power-of-two
 * subsampling close to the target size, scaled to at most [PREPARED_MAX_SIDE_PX], turned upright
 * from its EXIF orientation, then written as a new JPEG. `Bitmap.compress` writes no EXIF block,
 * so nothing of the original's metadata survives.
 */
class AndroidMediaPreparer(
    context: Context,
    private val directory: File = File(context.applicationContext.cacheDir, PREPARED_MEDIA_DIR),
    private val io: CoroutineDispatcher = Dispatchers.IO
) : MediaPreparer {

    private val resolver = context.applicationContext.contentResolver

    override suspend fun prepare(sourceUri: String): String? = withContext(io) {
        runCatching { prepareNow(Uri.parse(sourceUri)) }
            .onFailure { Log.w(TAG, "Cannot prepare a photo", it) }
            .getOrNull()
    }

    override fun clear() {
        directory.listFiles()?.forEach { it.delete() }
    }

    private fun prepareNow(source: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(source).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = open(source).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        val target = preparedSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, target.width, target.height)
        }
        val decoded = open(source).use { BitmapFactory.decodeStream(it, null, options) } ?: return null

        val prepared = upright(decoded, target.width, target.height, orientation)
        val file = File(directory.apply { mkdirs() }, "${UUID.randomUUID()}.jpg")
        try {
            file.outputStream().use { prepared.compress(Bitmap.CompressFormat.JPEG, PREPARED_JPEG_QUALITY, it) }
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            prepared.recycle()
        }
        return Uri.fromFile(file).toString()
    }

    /** Scales [bitmap] to [width] x [height] and applies the EXIF [orientation] in one pass. */
    private fun upright(bitmap: Bitmap, width: Int, height: Int, orientation: Int): Bitmap {
        val matrix = Matrix().apply {
            postScale(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            orientationTransform(orientation)?.let { (degrees, mirror) ->
                if (mirror) postScale(-1f, 1f)
                if (degrees != 0f) postRotate(degrees)
            }
        }
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        return result
    }

    private fun open(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: error("no stream for the photo")
}

/**
 * The largest power of two that subsamples [width] x [height] without going under
 * [targetWidth] x [targetHeight], so the decode costs little memory and the final scaling still
 * starts from enough pixels.
 */
internal fun sampleSizeFor(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
    var sample = 1
    while (width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) sample *= 2
    return sample
}

/**
 * What turns a photo with EXIF [orientation] upright: a clockwise rotation in degrees, after a
 * horizontal mirror when the second value is true. Null when nothing is needed or the value is
 * unknown.
 */
internal fun orientationTransform(orientation: Int): Pair<Float, Boolean>? = when (orientation) {
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0f to true
    ExifInterface.ORIENTATION_ROTATE_180 -> 180f to false
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f to true
    ExifInterface.ORIENTATION_TRANSPOSE -> 270f to true
    ExifInterface.ORIENTATION_ROTATE_90 -> 90f to false
    ExifInterface.ORIENTATION_TRANSVERSE -> 90f to true
    ExifInterface.ORIENTATION_ROTATE_270 -> 270f to false
    else -> null
}
