package com.randompic.app.simulation

import com.randompic.app.SessionFactory
import com.randompic.session.ClientSession
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope

/**
 * Debug builds only (issue #231): lets a tester play real games over the local Wi-Fi transport,
 * which decision D2 chose and #51 will ship, or over Nearby, which the app still uses.
 *
 * [overLocalNetwork] is read when a session starts, so a change applies to the next game. Every
 * phone of a room must make the same choice: the two transports do not see each other.
 */
class SwitchingSessionFactory(
    private val nearby: SessionFactory,
    private val localNetwork: SessionFactory,
    private val overLocalNetwork: () -> Boolean
) : SessionFactory {

    private val chosen: SessionFactory get() = if (overLocalNetwork()) localNetwork else nearby

    override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession = chosen.host(player, scope)

    override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession = chosen.guest(player, scope)

    override fun release() {
        nearby.release()
        localNetwork.release()
    }
}
