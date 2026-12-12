package com.randompic.android.transport

import android.content.Context
import android.net.Uri
import android.util.Log
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.coroutines.CoroutineScope
import java.io.File

/** Received photos live in the app's private cache, never in shared storage. */
private const val RECEIVED_MEDIA_DIR = "received_media"

/** The Nearby transport of the app. [scope] should run on an IO dispatcher: it copies received photos. */
fun nearbySessionTransport(
    context: Context,
    scope: CoroutineScope,
    diagnostics: DiagnosticLog = DiagnosticLog.NoOp
): NearbySessionTransport {
    val appContext = context.applicationContext
    return NearbySessionTransport(
        newClient = { listener -> GmsNearbyClient(appContext, listener) },
        assembler = receivedMediaAssembler(appContext),
        scope = scope,
        diagnostics = diagnostics,
        log = { Log.i("NearbyTransport", it) }
    )
}

internal fun receivedMediaAssembler(context: Context) = MediaPayloadAssembler(
    DirectoryMediaFiles(
        directory = File(context.cacheDir, RECEIVED_MEDIA_DIR),
        isImage = ::isDecodableImage,
        uriOf = { Uri.fromFile(it).toString() }
    )
)
