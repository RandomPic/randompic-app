package com.randompic.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.randompic.android.transport.NearbyPermissions

/**
 * Wraps an action so it only runs once the Nearby permissions are granted, asking for them first
 * if needed. [onDenied] lets the caller explain why nothing happened.
 */
@Composable
fun rememberNearbyPermissionGate(onDenied: () -> Unit): (action: () -> Unit) -> Unit {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val action = pendingAction
        pendingAction = null
        if (results.values.all { it }) action?.invoke() else onDenied()
    }
    return remember(launcher, context) {
        { action ->
            if (NearbyPermissions.allGranted(context)) {
                action()
            } else {
                pendingAction = action
                launcher.launch(NearbyPermissions.runtimePermissions().toTypedArray())
            }
        }
    }
}
