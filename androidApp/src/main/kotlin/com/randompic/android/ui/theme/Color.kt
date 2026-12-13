package com.randompic.android.ui.theme

import androidx.compose.ui.graphics.Color

// The prototype's palette (tag legacy-v0), made readable for issue #52. The iOS app has the same
// one (iosApp/iosApp/Screens/Theme.swift); PaletteContrastTest checks both. Every text reaches
// 4.5:1 on what it is drawn on, every outline and control 3:1.

/** Fills only, under white text (5.1:1): the main buttons, the chosen vote, the winner's score. */
val PrimaryPurple = Color(0xFF5E5CE6)

/** The accent, for text, outlines and controls: at least 4.9:1 on every background of the app. */
val PrimaryPurpleLight = Color(0xFFA6A5F6)
val BackgroundDark = Color(0xFF13131D)
val SurfaceDark = Color(0xFF1E1E2C)
val SurfaceVariantDark = Color(0xFF2C2C3E)
val TextPrimary = Color(0xFFFFFFFF)

/** Second-rank text, and what is disabled: at least 4.7:1, even on [SurfaceDisabled]. */
val TextSecondary = Color(0xFFA8A8B9)
val ErrorRed = Color(0xFFFF6B6B)

/** Disabled fill for primary buttons; sits between surface and primary. */
val SurfaceDisabled = Color(0xFF3A3A4C)
