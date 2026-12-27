package com.randompic.android.transport

import android.content.Context
import android.util.Log
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.transport.nearby.NearbySessionTransport
import com.randompic.transport.tcp.JdkSessionCrypto
import com.randompic.transport.tcp.TcpNearbyClient
import kotlinx.coroutines.CoroutineScope
import java.io.File

/** Photos being received over the local network, until the transfer ends (private cache). */
private const val LAN_STAGING_DIR = "lan_incoming"

/**
 * The local TCP transport of the app (issue #44, option c of decision D2): the same
 * [NearbySessionTransport] as [nearbySessionTransport], over [TcpNearbyClient] instead of Nearby.
 * [scope] should run on an IO dispatcher. Debug builds can play real games over it (issue #231); the
 * release build stays on Nearby until #51.
 */
fun lanSessionTransport(
    context: Context,
    scope: CoroutineScope,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp
): NearbySessionTransport {
    val platform = defaultLanPlatform(context)
    return NearbySessionTransport(
        newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, scope) },
        assembler = receivedMediaAssembler(context.applicationContext),
        scope = scope,
        diagnostics = diagnostics,
        log = { Log.i("LanTransport", it) }
    )
}

/** A platform whose staging directory starts empty: a killed process can leave partial photos there. */
internal fun defaultLanPlatform(context: Context): AndroidLanPlatform {
    val staging = File(context.applicationContext.cacheDir, LAN_STAGING_DIR)
    staging.deleteRecursively()
    return AndroidLanPlatform(context, staging)
}
