package com.randompic.android.simulation

import android.content.Context
import com.randompic.android.game.SimulatedGames

/** Release builds have no simulated games (issue #19): the debug twin of this file provides them. */
@Suppress("UNUSED_PARAMETER")
fun simulatedGames(context: Context): SimulatedGames? = null
