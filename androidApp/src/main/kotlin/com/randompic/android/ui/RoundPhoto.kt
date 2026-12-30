package com.randompic.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The longest side a round photo is decoded at: enough for a phone screen, far from a full photo. */
private const val MAX_PHOTO_SIDE_PX = 2048

/**
 * The round's photo, or a placeholder while it is on its way ([mediaUri] null) or unreadable.
 * While not [visible], the placeholder stays though the photo is decoded, ready to show at once.
 * Decoded here rather than with an image library: one photo at a time needs no cache.
 */
@Composable
fun RoundPhoto(
    mediaUri: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    visible: Boolean = true
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, mediaUri) {
        value = mediaUri?.let { withContext(Dispatchers.IO) { decodeSampled(context, it, MAX_PHOTO_SIDE_PX) } }
    }
    val shape = RoundedCornerShape(24.dp)
    val colors = MaterialTheme.colorScheme
    val photo = bitmap

    if (photo != null && visible) {
        Image(
            bitmap = photo.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape).background(colors.surfaceVariant).testTag(TestTags.ROUND_PHOTO)
        )
    } else {
        Box(
            modifier = modifier.clip(shape).background(colors.surfaceVariant).testTag(TestTags.PHOTO_LOADING),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.loading_photo),
                color = colors.onSurface,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** Reads the photo at [uri] (`content:` or `file:`), scaled down so its longest side is near [maxSide]. */
internal fun decodeSampled(context: Context, uri: String, maxSide: Int): Bitmap? = runCatching {
    val parsed = Uri.parse(uri)
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(maxOf(bounds.outWidth, bounds.outHeight), maxSide)
    }
    resolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, options) }
}.getOrNull()

/** The largest power of two that keeps [longestSide] at or above [maxSide] once divided. */
internal fun sampleSizeFor(longestSide: Int, maxSide: Int): Int {
    var sample = 1
    while (longestSide / (sample * 2) >= maxSide) sample *= 2
    return sample
}
