package com.randompic.android.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

/** Shared page chrome: the app gradient, inside the system bars and the display cutout. */
@Composable
fun ScreenBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.surface, colors.background)))
            .safeDrawingPadding()
            .padding(24.dp),
        content = content
    )
}

/** The filled buttons of the main actions: white on the deep purple, readable grey once disabled. */
@Composable
fun mainButtonColors(): ButtonColors {
    val colors = MaterialTheme.colorScheme
    return ButtonDefaults.buttonColors(
        containerColor = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        disabledContainerColor = SurfaceDisabled,
        disabledContentColor = colors.onSurfaceVariant
    )
}

/** The outlined buttons of the other actions: text in the accent, grey once disabled. */
@Composable
fun outlinedButtonColors(): ButtonColors {
    val colors = MaterialTheme.colorScheme
    return ButtonDefaults.outlinedButtonColors(
        contentColor = colors.primary,
        disabledContentColor = colors.onSurfaceVariant
    )
}

/** The outline of [outlinedButtonColors]' buttons, in the colour of their text. */
@Composable
fun outlinedButtonBorder(enabled: Boolean = true): BorderStroke {
    val colors = MaterialTheme.colorScheme
    return BorderStroke(2.dp, if (enabled) colors.primary else colors.onSurfaceVariant)
}

/**
 * From this font scale on (Android goes up to 2), a screen lets its fixed parts scroll with its
 * content, so that the list between them keeps room (issue #52).
 */
internal const val LARGE_TEXT_SCALE = 1.5f
