package com.randompic.android.ui

import androidx.compose.runtime.Composable

/** Release builds show no way into a simulated game (issue #19); the debug twin does. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SimulatedGameEntry(enabled: Boolean, onStart: (simulatedPlayers: Int) -> Unit) = Unit
