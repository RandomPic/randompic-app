package com.randompic.android.game

import android.content.Context
import com.randompic.android.transport.NearbySessionTransport
import com.randompic.android.transport.nearbySessionTransport
import com.randompic.android.transport.receivedMediaAssembler
import com.randompic.session.ClientSession
import com.randompic.session.DEFAULT_REVEAL_HOLD_MS
import com.randompic.session.ClientSessionController
import com.randompic.session.HostSession
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Makes the session controllers the screens drive. One session at a time. */
interface SessionFactory {
    /** [scope] runs on the main thread: the controllers are not thread-safe. */
    fun host(player: LocalPlayer, scope: CoroutineScope): HostSession

    fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession

    /** Releases what the sessions shared, once the screens are gone for good. */
    fun release()
}

/**
 * The app's sessions, over Nearby Connections. Every session reuses one transport: a controller
 * serves one session and stops reading the transport when it ends, so the next one can.
 */
class NearbySessionFactory(context: Context) : SessionFactory {

    private val appContext = context.applicationContext

    /** The transport copies received photos to disk, so it works off the main thread. */
    private val transportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val transport: NearbySessionTransport by lazy {
        nearbySessionTransport(appContext, transportScope)
    }

    init {
        // Photos received by a session whose process was killed go now (audit S6, PRIVACY.md).
        receivedMediaAssembler(appContext).clear()
    }

    override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession =
        HostSessionController(
            transport,
            scope,
            player,
            clock = System::currentTimeMillis,
            revealHoldMs = DEFAULT_REVEAL_HOLD_MS
        )

    override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession =
        ClientSessionController(transport, scope, player, clock = System::currentTimeMillis)

    override fun release() = transportScope.cancel()
}
