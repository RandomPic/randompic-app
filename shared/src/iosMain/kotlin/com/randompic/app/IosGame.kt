package com.randompic.app

import com.randompic.app.simulation.FakeNetworkGames
import com.randompic.app.simulation.MediaFiles
import com.randompic.app.simulation.SampleImages
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.media.AnalysisStore
import com.randompic.media.MediaPreparer
import com.randompic.media.NoClassifier
import com.randompic.media.PhotoClassifier
import com.randompic.model.MIN_PHOTOS_RANGE
import com.randompic.model.ROUNDS_RANGE
import com.randompic.session.ClientSession
import com.randompic.session.ClientSessionController
import com.randompic.session.DEFAULT_REVEAL_HOLD_MS
import com.randompic.session.HostSession
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import com.randompic.transport.SessionTransport
import com.randompic.transport.tcp.Stoppable
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

// What the iOS app needs to run the shared GameController (issue #47, ADR 0014).

/** The lowest minimum of photos the host can set (decision D1); Swift sees no `IntRange`. */
val MIN_PHOTOS_LOWEST: Int get() = MIN_PHOTOS_RANGE.first

/** The highest minimum of photos the host can set (decision D1). */
val MIN_PHOTOS_HIGHEST: Int get() = MIN_PHOTOS_RANGE.last

/** The fewest rounds the host can set (issue #234). */
val ROUNDS_LOWEST: Int get() = ROUNDS_RANGE.first

/** The most rounds the host can set (issue #234). */
val ROUNDS_HIGHEST: Int get() = ROUNDS_RANGE.last

/** Wall-clock time in milliseconds. */
fun iosNowMs(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

/**
 * Prepares the photos the player brings (audit S5). Swift cannot implement a Kotlin `suspend`
 * function, so the app implements this callback version: call [onPrepared] once, from any thread,
 * with the prepared copy's URI or null.
 */
interface SwiftPhotoPreparer {
    fun prepare(sourceUri: String, onPrepared: (String?) -> Unit)

    fun clear()
}

private class CallbackMediaPreparer(private val swift: SwiftPhotoPreparer) : MediaPreparer {
    override suspend fun prepare(sourceUri: String): String? = suspendCancellableCoroutine { call ->
        swift.prepare(sourceUri) { uri -> if (call.isActive) call.resume(uri) }
    }

    override fun clear() = swift.clear()
}

/** The game's controller, on the main thread, for the whole life of the app. */
fun iosGameController(
    players: LocalPlayerStore,
    sessions: SessionFactory,
    preparer: SwiftPhotoPreparer,
    simulatedGames: SimulatedGames?,
    /** Vision (issue #49), or null for none: no photo is then left out for its category. */
    classifier: PhotoClassifier?,
    /** Keeps the analyses between launches (issue #49), or null to keep them for this process. */
    analysisStore: AnalysisStore?,
    /** What a bug report tells of the games (issue #53). */
    diagnostics: DiagnosticLog
): GameController = GameController(
    players = players,
    sessions = sessions,
    preparer = CallbackMediaPreparer(preparer),
    scope = MainScope(),
    simulatedGames = simulatedGames,
    clock = ::iosNowMs,
    classifier = classifier ?: NoClassifier,
    analysisStore = analysisStore,
    diagnostics = diagnostics
)

/** The state the screens show now; `uiState.value` reaches Swift untyped. */
val GameController.currentUiState: GameUiState get() = uiState.value

/** Calls [onChange] on the main thread with each state, the current one first, until stopped. */
fun GameController.watchUiState(onChange: (GameUiState) -> Unit): Stoppable {
    val scope = MainScope()
    scope.launch { uiState.collect { onChange(it) } }
    return Stoppable { scope.cancel() }
}

/**
 * The iOS app's sessions. Every session reuses the one transport that [newTransport] makes for the
 * first one: a controller stops reading the transport when its session ends, so the next can. The
 * transport lives as long as the app.
 */
class IosSessionFactory(
    newTransport: () -> SessionTransport,
    private val diagnostics: DiagnosticLog
) : SessionFactory {
    private val transport by lazy(newTransport)

    override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession =
        HostSessionController(
            transport,
            scope,
            player,
            clock = ::iosNowMs,
            revealHoldMs = DEFAULT_REVEAL_HOLD_MS,
            diagnostics = diagnostics
        )

    override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession =
        ClientSessionController(transport, scope, player, clock = ::iosNowMs)

    override fun release() = Unit
}

/**
 * Debug builds only (issue #19): games against simulated players, with the app's files and images.
 * With [resultsWaitForTheHost], each result stays until the host taps "Next round" (the UI tests,
 * issue #86); otherwise the next photo comes on its own, as in a real game.
 */
fun iosSimulatedGames(files: MediaFiles, sampleImages: SampleImages, resultsWaitForTheHost: Boolean): SimulatedGames =
    FakeNetworkGames(
        files,
        sampleImages,
        clock = ::iosNowMs,
        revealHoldMs = if (resultsWaitForTheHost) null else DEFAULT_REVEAL_HOLD_MS
    )
