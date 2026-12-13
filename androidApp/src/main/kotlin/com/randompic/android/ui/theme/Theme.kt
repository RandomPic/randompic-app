package com.randompic.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * `primary` is the light accent, so that Material's own text buttons, switches, check boxes and
 * focused fields are readable; the deep purple fills are `primaryContainer` (issue #52).
 */
internal val DarkColorScheme = darkColorScheme(
    primary = PrimaryPurpleLight,
    onPrimary = BackgroundDark,
    primaryContainer = PrimaryPurple,
    onPrimaryContainer = TextPrimary,
    secondary = PrimaryPurpleLight,
    onSecondary = BackgroundDark,
    background = BackgroundDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = TextSecondary,
    error = ErrorRed,
    onError = BackgroundDark
)

/** The app has a single dark look, as in the prototype, so there is no light scheme. */
@Composable
fun RandomPicTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        content = content
    )
}
