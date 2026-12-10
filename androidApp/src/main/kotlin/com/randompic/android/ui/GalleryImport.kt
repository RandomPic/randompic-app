package com.randompic.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.randompic.android.R
import com.randompic.android.media.GalleryPermissions
import com.randompic.android.media.MediaStoreSource
import com.randompic.media.MediaAccess
import com.randompic.media.MediaSource

/**
 * What the lobby's import button does (decision D1): photos drawn from the gallery when the build
 * declares its permission and the player shares it, else the system picker.
 *
 * The gallery is asked for only from this button, never at launch, and only after
 * [GalleryExplanationDialog] has said why. With only some photos shared (Android 14+), each tap
 * asks again, so the player can change which ones.
 */
@Composable
fun rememberGalleryImport(onGallery: (MediaSource) -> Unit, onPicker: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val gallery by rememberUpdatedState(onGallery)
    val picker by rememberUpdatedState(onPicker)
    var explaining by remember { mutableStateOf(false) }

    fun importWith(access: MediaAccess) {
        if (access == MediaAccess.PICKER) picker() else gallery(MediaStoreSource(context.contentResolver, access))
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        importWith(GalleryPermissions.access(context))
    }
    fun ask() = launcher.launch(GalleryPermissions.toRequest().toTypedArray())

    if (explaining) {
        GalleryExplanationDialog(
            onAllow = { explaining = false; ask() },
            onPickInstead = { explaining = false; picker() },
            onDismiss = { explaining = false }
        )
    }

    return {
        if (!GalleryPermissions.declared(context)) {
            picker()
        } else {
            when (GalleryPermissions.access(context)) {
                MediaAccess.FULL -> importWith(MediaAccess.FULL)
                MediaAccess.LIMITED -> ask()
                MediaAccess.PICKER -> explaining = true
            }
        }
    }
}

/** The gallery as far as the player shares it, or null when this build or the player gives none. */
fun gallerySource(context: Context): MediaSource? {
    if (!GalleryPermissions.declared(context)) return null
    val access = GalleryPermissions.access(context)
    return if (access == MediaAccess.PICKER) null else MediaStoreSource(context.contentResolver, access)
}

/** Why the game asks for the gallery, before the system does; the picker stays one tap away. */
@Composable
fun GalleryExplanationDialog(onAllow: () -> Unit, onPickInstead: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gallery_title)) },
        text = { Text(stringResource(R.string.gallery_explanation)) },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.gallery_allow)) } },
        dismissButton = { TextButton(onClick = onPickInstead) { Text(stringResource(R.string.gallery_pick_instead)) } }
    )
}
