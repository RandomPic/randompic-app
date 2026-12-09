package com.randompic.android.game

import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope

/**
 * Debug builds only (issue #19): a game hosted on this phone that simulated players join, so a
 * whole game can be played on one emulator. The release build has none: `simulatedGames()` returns
 * null there, and the start screen shows no way in.
 */
interface SimulatedGames {
    /**
     * Hosts a game on this phone and lets [simulatedPlayers] simulated players look for it. Each
     * asks to join (the host accepts as usual), offers sample photos and votes in every round.
     * Closing the session sends them away. [scope] runs on the main thread.
     */
    fun host(player: LocalPlayer, scope: CoroutineScope, simulatedPlayers: Int): HostSession

    companion object {
        val PLAYER_COUNTS = 2..5
    }
}
