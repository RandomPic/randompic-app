package com.randompic.android.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.randompic.media.MediaAccess

/**
 * The gallery permissions of decision D1, which depend on the Android version, and the access
 * they give. On Android 14+, the player can share only some photos: the system then grants
 * READ_MEDIA_VISUAL_USER_SELECTED instead of READ_MEDIA_IMAGES.
 */
object GalleryPermissions {

    // The names are string constants copied at build time, and each is only used from its API level.
    @SuppressLint("InlinedApi")
    fun toRequest(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** What the player let the app see, from what [isGranted] says of each permission. */
    @SuppressLint("InlinedApi")
    fun access(sdkInt: Int = Build.VERSION.SDK_INT, isGranted: (String) -> Boolean): MediaAccess = when {
        sdkInt >= Build.VERSION_CODES.TIRAMISU && isGranted(Manifest.permission.READ_MEDIA_IMAGES) -> MediaAccess.FULL
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.LIMITED
        sdkInt < Build.VERSION_CODES.TIRAMISU && isGranted(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaAccess.FULL
        else -> MediaAccess.PICKER
    }

    fun access(context: Context): MediaAccess = access {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * True when the build declares the gallery permission of this Android version. A build made
     * without it (in case Google Play refuses READ_MEDIA_IMAGES) imports with the picker alone.
     */
    fun declared(requested: Collection<String>, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        toRequest(sdkInt).first() in requested

    fun declared(context: Context): Boolean {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        return declared(info.requestedPermissions?.toList().orEmpty())
    }
}
