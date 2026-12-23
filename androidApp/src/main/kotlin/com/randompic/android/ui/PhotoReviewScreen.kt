package com.randompic.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.LARGE_TEXT_SCALE
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.app.PhotoReview
import com.randompic.app.ReviewPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The side a thumbnail is decoded at, in pixels: sharp in a column of a large phone. */
private const val THUMBNAIL_SIDE_PX = 320

/** The memory the review's thumbnails may hold: about a hundred of them. */
private const val THUMBNAIL_CACHE_BYTES = 40 * 1024 * 1024

/** The longest side of a photo shown large, in pixels. */
private const val ENLARGED_SIDE_PX = 2048

/**
 * The photos drawn for the player, before any of them is sent (decision D1, amended on 13 Dec. 2026,
 * issue #206). A tap takes a photo out, and another one drawn at random takes its place, marked new;
 * a long press shows a photo large until the finger lifts, and TalkBack's "Enlarge" action does the
 * same. Confirming sends the pool's manifest; back closes the review without sending anything.
 *
 * Nothing but the photos themselves is shown: no date, album or file name (spec §4).
 */
@Composable
fun PhotoReviewScreen(
    review: PhotoReview,
    onPhotoTurnedDown: (String) -> Unit,
    onUndo: () -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens the system picker for more photos while the pool is short; null hides the button. */
    onPickMore: (() -> Unit)? = null,
    /** Opens the photo filters: a changed filter replaces only the photos it leaves out. Null hides it. */
    onFiltersClicked: (() -> Unit)? = null
) {
    val thumbnails = remember { ThumbnailCache(THUMBNAIL_SIDE_PX, THUMBNAIL_CACHE_BYTES) }
    // The photo shown large: held while the finger stays down, or opened by TalkBack until closed.
    var enlarged by remember { mutableStateOf<Enlarged?>(null) }
    BackHandler { if (enlarged != null) enlarged = null else onBack() }

    // At large font sizes the texts and the buttons scroll with the photos, as in the lobby.
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val actions = @Composable { ReviewActions(review, onUndo, onConfirm, onPickMore) }
    val colors = MaterialTheme.colorScheme

    Box(modifier = modifier.fillMaxSize()) {
        ScreenBackground {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.back), color = colors.onBackground)
                    }
                    if (onFiltersClicked != null) {
                        TextButton(onClick = onFiltersClicked, modifier = Modifier.testTag(TestTags.FILTERS_BUTTON)) {
                            Text(stringResource(R.string.filters_button), color = colors.secondary)
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    fullWidth { ReviewHeader(review) }
                    itemsIndexed(review.photos, key = { _, photo -> photo.uri }) { index, photo ->
                        ReviewThumbnail(
                            photo = photo,
                            position = index + 1,
                            count = review.photos.size,
                            thumbnails = thumbnails,
                            onTurnDown = { onPhotoTurnedDown(photo.uri) },
                            onHold = { enlarged = Enlarged(photo.uri, held = true) },
                            onRelease = { if (enlarged?.held == true) enlarged = null },
                            onEnlarge = { enlarged = Enlarged(photo.uri, held = false) }
                        )
                    }
                    if (largeText) fullWidth { actions() }
                }
                if (!largeText) {
                    Spacer(Modifier.height(16.dp))
                    actions()
                }
            }
        }
        enlarged?.let { shown ->
            EnlargedPhoto(uri = shown.uri, held = shown.held, thumbnails = thumbnails, onClose = { enlarged = null })
        }
    }
}

private data class Enlarged(val uri: String, val held: Boolean)

private fun LazyGridScope.fullWidth(content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }) { content() }

/** The title, the count against the minimum, and what the player should know before confirming. */
@Composable
private fun ReviewHeader(review: PhotoReview) {
    val colors = MaterialTheme.colorScheme
    val count = review.photos.size
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(if (review.renewal) R.string.review_title_renewal else R.string.review_title),
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.onBackground
        )
        Text(
            text = pluralStringResource(R.plurals.review_count, count, count, review.wanted),
            style = MaterialTheme.typography.titleMedium,
            // While photos are drawn, the count goes up: it is short only once the draw is over.
            color = if (count < review.wanted && !review.drawing) colors.error else colors.onBackground
        )
        listOf(R.string.review_hint, R.string.review_only_these, R.string.review_keep_screen).forEach {
            Text(text = stringResource(it), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        // While photos are drawn, a bar shows it; the same room stays empty otherwise.
        Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
            if (review.drawing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (review.drawing && count == 0) {
            Text(
                text = stringResource(R.string.review_drawing),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
            )
        }
    }
}

/** One photo of the pool: a tap takes it out, a long press shows it large while held. */
@Composable
private fun ReviewThumbnail(
    photo: ReviewPhoto,
    position: Int,
    count: Int,
    thumbnails: ThumbnailCache,
    onTurnDown: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onEnlarge: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val bitmap by produceState(thumbnails[photo.uri], photo.uri) {
        if (value == null) value = thumbnails.load(context, photo.uri)
    }
    val description = stringResource(if (photo.isNew) R.string.review_new_photo else R.string.review_photo, position, count)
    val turnDownLabel = stringResource(R.string.review_turn_down)
    val enlargeLabel = stringResource(R.string.review_enlarge)
    val turnDown by rememberUpdatedState(onTurnDown)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant)
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().testTag(TestTags.REVIEW_THUMBNAIL)
            )
        }
        // Over the photo: what a finger and TalkBack act on, with the badge it reads as one.
        Box(
            modifier = Modifier
                .matchParentSize()
                .testTag(TestTags.reviewPhoto(position - 1))
                .pointerInput(photo.uri) {
                    detectTapGestures(
                        onPress = {
                            tryAwaitRelease()
                            release()
                        },
                        onLongPress = { hold() },
                        onTap = { turnDown() }
                    )
                }
                .clearAndSetSemantics {
                    contentDescription = description
                    onClick(label = turnDownLabel) { onTurnDown(); true }
                    customActions = listOf(CustomAccessibilityAction(enlargeLabel) { onEnlarge(); true })
                }
        ) {
            if (photo.isNew) {
                Text(
                    text = stringResource(R.string.review_new),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(colors.primaryContainer, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/** Undo the last photo taken out, pick more when short, and confirm the pool. */
@Composable
private fun ReviewActions(review: PhotoReview, onUndo: () -> Unit, onConfirm: () -> Unit, onPickMore: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val textColors = ButtonDefaults.textButtonColors(contentColor = colors.secondary, disabledContentColor = colors.onSurfaceVariant)
    val count = review.photos.size
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onUndo, enabled = review.canUndo, colors = textColors) {
                Text(stringResource(R.string.review_undo))
            }
            if (onPickMore != null && count < review.wanted) {
                TextButton(onClick = onPickMore, colors = textColors) {
                    Text(stringResource(R.string.review_pick_more), textAlign = TextAlign.End)
                }
            }
        }
        Button(
            onClick = onConfirm,
            enabled = count > 0 && !review.drawing,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)),
            colors = mainButtonColors()
        ) {
            Text(
                text = pluralStringResource(R.plurals.review_confirm, count, count),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * The photo at [uri] over the whole screen. [held] by a long press, it goes when the finger lifts;
 * opened by TalkBack, a tap or back closes it. Its thumbnail shows while the photo is read.
 */
@Composable
private fun EnlargedPhoto(uri: String, held: Boolean, thumbnails: ThumbnailCache, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    // The thumbnail stands in until the photo itself is read; then [full] is true.
    var full by remember(uri) { mutableStateOf(false) }
    val bitmap by produceState(thumbnails[uri], uri) {
        withContext(Dispatchers.IO) { decodeUpright(context, uri, ENLARGED_SIDE_PX) }?.let {
            value = it
            full = true
        }
    }
    val description = stringResource(R.string.review_enlarged)
    val closeLabel = stringResource(R.string.review_close)
    val close by rememberUpdatedState(onClose)

    Box(modifier = Modifier.fillMaxSize().background(colors.background.copy(alpha = 0.96f))) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(16.dp)
                    // The screenshot tests wait for the photo itself, not its thumbnail.
                    .then(if (full) Modifier.testTag(TestTags.ENLARGED_IMAGE) else Modifier)
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .testTag(TestTags.ENLARGED_PHOTO)
                // Takes the other fingers' taps, so nothing under it is taken out by accident.
                .pointerInput(held) { detectTapGestures { if (!held) close() } }
                .clearAndSetSemantics {
                    contentDescription = description
                    if (!held) onClick(label = closeLabel) { onClose(); true }
                }
        )
    }
}
