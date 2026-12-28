package com.randompic.app

import com.randompic.media.ImportFilters
import com.randompic.media.MediaPreparer
import com.randompic.model.SessionState
import com.randompic.session.ClientError
import com.randompic.session.ClientSession
import com.randompic.session.ClientSessionController
import com.randompic.session.DEFAULT_COME_BACK_MS
import com.randompic.session.HostSession
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import com.randompic.session.SimulatedParty
import com.randompic.session.controllerScope
import com.randompic.transport.fake.FakeTransport
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * A guest's phone whose connection to the host drops, as the screens' controller sees it (issue
 * #236): the player who joins the same game again finds their photos, and nothing of them stays on
 * the phone once nobody can come back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComingBackTest {

    private class Me : LocalPlayerStore {
        override val playerId = "me"
        override var displayName = "Me"
        override var importFilters = ImportFilters()
    }

    /** Prepared copies, readable by [phone] until cleared. */
    private class Copies(private val phone: FakeTransport) : MediaPreparer {
        val stored = mutableSetOf<String>()
        var prepareMs = 0L
        override suspend fun prepare(sourceUri: String): String {
            delay(prepareMs)
            val uri = "file:///prepared/${sourceUri.substringAfterLast('/')}"
            phone.addLocalMedia(uri, sourceUri.encodeToByteArray())
            stored += uri
            return uri
        }
        override fun clear() = stored.clear()
    }

    private class Radio(private val test: TestScope, private val phone: FakeTransport) : SessionFactory {
        override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession = error("this phone never hosts")
        override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession =
            ClientSessionController(phone, scope, player) { test.testScheduler.currentTime }
        override fun release() = Unit
    }

    private class Phone(test: TestScope, val party: SimulatedParty) {
        val transport: FakeTransport = party.network.newDevice()
        val copies = Copies(transport)
        val game = GameController(
            players = Me(),
            sessions = Radio(test, transport),
            preparer = copies,
            scope = test.controllerScope(),
            clock = { test.testScheduler.currentTime }
        )
        val ui: GameUiState get() = game.uiState.value
        val pool: Set<String>
            get() = party.host.state.value.session.mediaOwners.filterValues { it == "me" }.keys
    }

    private fun TestScope.join(
        phone: Phone,
        host: HostSessionController = phone.party.host,
        room: FakeTransport = phone.party.hostTransport
    ) {
        phone.game.findGames()
        phone.game.joinGame(room.endpointId)
        phone.game.acceptConnection()
        host.acceptConnection(phone.transport.endpointId)
        advanceUntilIdle()
    }

    private fun TestScope.bring(phone: Phone, vararg names: String) {
        phone.game.reviewPickedPhotos(names.map { "content://gallery/$it" })
        phone.game.confirmPhotos()
        advanceUntilIdle()
    }

    private fun TestScope.drop(phone: Phone) {
        phone.party.network.cut(phone.party.hostTransport, phone.transport)
        advanceUntilIdle()
        assertEquals(GameError.Guest(ClientError.HostLost), phone.ui.error)
        assertNull(phone.ui.session)
    }

    /** A party with Bob, and this phone in the lobby with two photos. */
    private fun TestScope.inTheLobby(): Phone {
        val party = SimulatedParty(this)
        party.joinedGuest("p-bob", "Bob")
        party.importHostPhoto("a1", byteArrayOf(1))
        return Phone(this, party).also {
            join(it)
            bring(it, "1", "2")
        }
    }

    @Test
    fun thePlayerWhoComesBackStillHasTheirPhotosInTheGame() = runTest {
        val phone = inTheLobby()
        val pool = phone.pool
        assertEquals(2, pool.size)
        phone.party.host.startGame()
        advanceUntilIdle()

        drop(phone)
        assertEquals(2, phone.copies.stored.size, "kept in case the player comes back")
        join(phone)

        assertEquals(SessionState.IN_ROUND, phone.ui.session?.state)
        assertNotNull(phone.ui.currentRoundUri, "the photo on screen came again")
        // Every photo of the game is drawn, theirs included, and each reaches the host.
        val host = phone.party.host
        val drawn = mutableSetOf<String>()
        while (host.state.value.session.state == SessionState.IN_ROUND) {
            drawn += host.state.value.session.currentRound!!.mediaItemId
            assertNotNull(host.state.value.currentRoundUri)
            advanceTimeBy(host.state.value.session.currentRound!!.deadlineAtMs!! - testScheduler.currentTime + 1)
            advanceUntilIdle()
            host.nextRound()
            advanceUntilIdle()
        }
        assertEquals(pool + "a1", drawn)
        // The delay no longer matters: the copies live as long as the session.
        advanceTimeBy(DEFAULT_COME_BACK_MS + 1)
        runCurrent()
        assertEquals(2, phone.copies.stored.size)
        // Picked again, a photo of the session is not offered twice.
        host.returnToLobby()
        advanceUntilIdle()
        bring(phone, "1")
        assertEquals(pool, phone.pool)
        phone.game.close()
        assertTrue(phone.copies.stored.isEmpty())
    }

    @Test
    fun aDropInTheLobbyKeepsThePhotosToo() = runTest {
        val phone = inTheLobby()
        val pool = phone.pool
        drop(phone)
        assertTrue(phone.pool.isEmpty(), "in the lobby, the player left")
        join(phone)
        assertEquals(pool, phone.pool)
        phone.game.close()
    }

    @Test
    fun aPhotoStillBeingPreparedAtTheDropCanBeChosenAgain() = runTest {
        val phone = inTheLobby()
        phone.copies.prepareMs = 5_000
        phone.game.reviewPickedPhotos(listOf("content://gallery/3"))
        phone.game.confirmPhotos()
        runCurrent()
        assertNotNull(phone.ui.photoPreparation)
        phone.party.network.cut(phone.party.hostTransport, phone.transport)
        runCurrent()
        phone.copies.prepareMs = 0
        join(phone)
        assertEquals(2, phone.pool.size)

        bring(phone, "3")
        assertEquals(3, phone.pool.size)
        phone.game.close()
    }

    @Test
    fun theCopiesGoOnceNobodyIsWaitedFor() = runTest {
        val phone = inTheLobby()
        drop(phone)
        advanceTimeBy(DEFAULT_COME_BACK_MS + 1)
        runCurrent()
        assertTrue(phone.copies.stored.isEmpty())
        join(phone)
        assertTrue(phone.pool.isEmpty())
        phone.game.close()
    }

    @Test
    fun theCopiesGoWhenThePlayerLeavesOrTheGameGoesOnWithoutThem() = runTest {
        val phone = inTheLobby()
        drop(phone)
        phone.game.leaveSession()
        assertTrue(phone.copies.stored.isEmpty())

        join(phone)
        bring(phone, "1")
        drop(phone)
        phone.party.host.startGame()
        advanceUntilIdle()
        join(phone)
        assertEquals(GameError.Guest(ClientError.GameInProgress), phone.ui.error, "dropped in the lobby: not in this game")
        assertTrue(phone.copies.stored.isEmpty())
        phone.game.close()
    }

    @Test
    fun anotherGameDoesNotGetThePhotosOfTheLostOne() = runTest {
        val phone = inTheLobby()
        drop(phone)
        val room = phone.party.network.newDevice()
        val other = HostSessionController(
            transport = room,
            scope = controllerScope(),
            localPlayer = LocalPlayer("host-zoe", "Zoe"),
            clock = { testScheduler.currentTime },
            random = Random(6)
        ).also { it.start() }
        join(phone, other, room)

        assertEquals(listOf("host-zoe", "me"), other.state.value.session.players.map { it.id })
        assertTrue(other.state.value.session.mediaOwners.isEmpty())
        assertTrue(phone.copies.stored.isEmpty())
        phone.game.close()
        other.close()
    }
}
