package com.randompic.android.game

import android.content.Context
import com.randompic.app.SessionFactory
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.transport.nearby.NearbySessionTransport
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

/**
 * The app's sessions, over Nearby Connections, or over the transport that [newTransport] makes (the
 * debug builds' local Wi-Fi, issue #231). Every session reuses one transport: a controller serves
 * one session and stops reading the transport when it ends, so the next one can.
 */
class NearbySessionFactory(
    context: Context,
    private val diagnostics: DiagnosticLog = DiagnosticLog.NoOp,
    private val newTransport: (Context, CoroutineScope, DiagnosticLog) -> NearbySessionTransport = ::nearbySessionTransport
) : SessionFactory {

    private val appContext = context.applicationContext

    /** The transport copies received photos to disk, so it works off the main thread. */
    private val transportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val transport: NearbySessionTransport by lazy {
        newTransport(appContext, transportScope, diagnostics)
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
            revealHoldMs = DEFAULT_REVEAL_HOLD_MS,
            diagnostics = diagnostics
        )

    override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession =
        ClientSessionController(transport, scope, player, clock = System::currentTimeMillis)

    override fun release() = transportScope.cancel()
}
