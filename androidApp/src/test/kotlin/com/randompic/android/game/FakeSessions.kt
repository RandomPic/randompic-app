package com.randompic.android.game

import com.randompic.app.LocalPlayerStore
import com.randompic.app.SessionFactory
import com.randompic.game.GameModePresets
import com.randompic.media.MediaSource
import com.randompic.model.GameMode
import com.randompic.model.Player
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.sanitizeDisplayName
import com.randompic.session.ClientSession
import com.randompic.session.ClientSessionState
import com.randompic.session.HostSession
import com.randompic.session.HostSessionState
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/** A host session that records what the view model asks and shows the state the test sets. */
class FakeHostSession(val player: LocalPlayer) : HostSession {
    override val state = MutableStateFlow(
        HostSessionState(
            Session(
                id = "session",
                hostId = player.id,
                mode = GameModePresets.Competitive,
                players = listOf(Player(player.id, player.displayName, "local", isHost = true)),
                state = SessionState.LOBBY
            )
        )
    )
    val calls = mutableListOf<String>()
    var startable = false

    override fun start() { calls += "start" }
    override fun close() { calls += "close" }
    override fun acceptConnection(endpointId: String) { calls += "accept $endpointId" }
    override fun rejectConnection(endpointId: String) { calls += "reject $endpointId" }
    override fun addLocalMedia(media: Map<String, String>) { calls += "media $media" }
    override fun changeMode(mode: GameMode) { calls += "mode ${mode.name}" }
    override fun changeMinimumPhotos(minCount: Int) { calls += "minimum $minCount" }
    override fun changeRounds(totalRounds: Int) { calls += "rounds $totalRounds" }
    override fun canStart() = startable
    override fun startGame() { calls += "startGame" }
    override fun submitVote(guessedOwnerId: String) { calls += "vote $guessedOwnerId" }
    override fun nextRound() { calls += "nextRound" }
    override fun returnToLobby() { calls += "returnToLobby" }
    override fun endGame() { calls += "endGame" }
    override fun offerRenewal() { calls += "offerRenewal" }
    override fun dismissError() { calls += "dismissError" }
}

/** A guest session that records what the view model asks and shows the state the test sets. */
class FakeClientSession(val player: LocalPlayer) : ClientSession {
    override val state = MutableStateFlow(ClientSessionState(localPlayerId = player.id))
    val calls = mutableListOf<String>()

    override fun start() { calls += "start" }
    override fun leave() { calls += "leave" }
    override fun startDiscovery() { calls += "startDiscovery" }
    override fun cancelDiscovery() { calls += "cancelDiscovery" }
    override fun join(endpointId: String) { calls += "join $endpointId" }
    override fun acceptConnection() { calls += "accept" }
    override fun rejectConnection() { calls += "reject" }
    override fun addLocalMedia(media: Map<String, String>) { calls += "media $media" }
    override fun submitVote(guessedOwnerId: String) { calls += "vote $guessedOwnerId" }
    override fun dismissError() { calls += "dismissError" }
}

class FakeSessionFactory : SessionFactory {
    val hosts = mutableListOf<FakeHostSession>()
    val guests = mutableListOf<FakeClientSession>()
    var released = false

    override fun host(player: LocalPlayer, scope: CoroutineScope) = FakeHostSession(player).also { hosts += it }
    override fun guest(player: LocalPlayer, scope: CoroutineScope) = FakeClientSession(player).also { guests += it }
    override fun release() { released = true }
}

class InMemoryPlayerStore(override val playerId: String = "me", name: String = "Me") : LocalPlayerStore {
    override var displayName: String = name
        set(value) { sanitizeDisplayName(value)?.let { field = it } }
    override var importFilters: com.randompic.media.ImportFilters = com.randompic.media.ImportFilters()
}

/**
 * A [com.randompic.media.MediaPreparer] for view model tests: `content://x` is prepared as
 * `prepared://x`, a URI containing "broken" cannot be prepared, and each [clear] is counted.
 * With [passThrough], the prepared copy is the picked photo itself, for tests over the fake network.
 */
class FakeMediaPreparer(private val passThrough: Boolean = false) : com.randompic.media.MediaPreparer {
    val prepared = mutableListOf<String>()
    var clears = 0
        private set

    override suspend fun prepare(sourceUri: String): String? {
        if ("broken" in sourceUri) return null
        prepared += sourceUri
        return if (passThrough) sourceUri else sourceUri.replace("content://", "prepared://")
    }

    override fun clear() {
        clears++
    }
}

/** Draws from [source] and confirms the review as it is, as a player who turns nothing down. */
fun GameViewModel.bringFromGallery(source: MediaSource) {
    reviewGalleryPhotos(source)
    confirmPhotos()
}

/** Picks [uris] in the system picker and confirms them as they are. */
fun GameViewModel.bringPicked(uris: List<String>) {
    reviewPickedPhotos(uris)
    confirmPhotos()
}
