package com.randompic.app.simulation

import com.randompic.app.SimulatedGames
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.NoConstraint
import com.randompic.session.ClientSessionController
import com.randompic.session.DEFAULT_REVEAL_HOLD_MS
import com.randompic.session.HostSession
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import com.randompic.transport.fake.FakeNetwork
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Games against simulated players, on the fake network of `shared/` (issue #19). This phone runs
 * the real [HostSessionController] on a [LocalDeviceTransport], which reads and stores real photo
 * files; each simulated player runs the real [ClientSessionController] on its own fake device,
 * driven by a [SimulatedPlayer]. Nothing leaves the phone.
 *
 * Everything runs on the thread of the host's scope, the main thread in the apps: the fake network
 * and the controllers are not thread-safe. Debug builds only: the apps' release builds never make one.
 *
 * [revealHoldMs] is how long each result stays before the next photo comes on its own, as in a real
 * game; null keeps it until the host taps "Next round", so that a UI test reads a screen that holds
 * still.
 */
class FakeNetworkGames(
    private val files: MediaFiles,
    private val sampleImages: SampleImages,
    private val clock: () -> Long,
    private val random: Random = Random.Default,
    private val photosPerPlayer: Int = 3,
    private val voteDelayMs: LongRange = 1_500L..5_000L,
    private val revealHoldMs: Long? = DEFAULT_REVEAL_HOLD_MS
) : SimulatedGames {

    override fun host(player: LocalPlayer, scope: CoroutineScope, simulatedPlayers: Int): HostSession {
        require(simulatedPlayers in SimulatedGames.PLAYER_COUNTS) { "simulatedPlayers out of range: $simulatedPlayers" }
        // The room dies with the host's scope, or earlier when the host closes the session.
        val room = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val network = FakeNetwork(room, Random(random.nextLong()))
        val hostDevice = LocalDeviceTransport(network.newDevice(), files)
        val host = HostSessionController(
            hostDevice,
            scope,
            player,
            clock,
            Random(random.nextLong()),
            mode = withoutMinimum(GameModePresets.Competitive),
            revealHoldMs = revealHoldMs
        )

        repeat(simulatedPlayers) { index ->
            val simulated = LocalPlayer(id = "simulated-${index + 1}", displayName = NAMES[index % NAMES.size])
            val device = network.newDevice()
            SimulatedPlayer(
                controller = ClientSessionController(device, room, simulated, clock = clock),
                device = device,
                scope = room,
                random = Random(random.nextLong()),
                photos = List(photosPerPlayer) { sampleImages.image(simulated.displayName, index, it) },
                voteDelayMs = voteDelayMs
            ).start()
        }
        return SimulatedHostSession(host, room)
    }

    /**
     * The host's session; closing it also sends the simulated players away. It asks for no minimum
     * of photos, in any mode: someone testing alone could not reach the 20 to 100 photos of
     * decision D1 with the system picker, nor could the instrumented tests.
     */
    private class SimulatedHostSession(private val host: HostSession, private val room: CoroutineScope) : HostSession by host {
        override fun changeMode(mode: GameMode) = host.changeMode(withoutMinimum(mode))

        override fun changeMinimumPhotos(minCount: Int) = Unit

        override fun close() {
            host.close()
            room.cancel()
        }
    }

    private companion object {
        fun withoutMinimum(mode: GameMode): GameMode = mode.copy(importConstraint = NoConstraint)

        val NAMES = listOf("Ana (sim)", "Ben (sim)", "Chloe (sim)", "Dario (sim)", "Eve (sim)")
    }
}
