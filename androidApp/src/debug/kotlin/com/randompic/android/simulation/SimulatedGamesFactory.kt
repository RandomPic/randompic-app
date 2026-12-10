package com.randompic.android.simulation

import android.content.Context
import com.randompic.android.game.SimulatedGames

/** Debug builds: games against simulated players (issue #19). The release twin returns null. */
fun simulatedGames(context: Context): SimulatedGames? =
    FakeNetworkGames(CacheMediaFiles(context.applicationContext), DrawnSampleImages)
