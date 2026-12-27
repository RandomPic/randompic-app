package com.randompic.app.simulation

import com.randompic.app.SessionFactory
import com.randompic.session.ClientSession
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The debug builds' choice of transport for real games (issue #231). */
class SwitchingSessionFactoryTest {

    private val calls = mutableListOf<String>()

    /** Says which transport was asked for, and stops there: no session is needed. */
    private inner class Recorded(private val name: String) : SessionFactory {
        override fun host(player: LocalPlayer, scope: CoroutineScope): HostSession = stop("$name host")
        override fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession = stop("$name guest")
        override fun release() {
            calls += "$name release"
        }

        private fun stop(call: String): Nothing {
            calls += call
            throw Asked()
        }
    }

    private class Asked : Exception()

    private var overLocalNetwork = false
    private val factory = SwitchingSessionFactory(Recorded("nearby"), Recorded("wifi")) { overLocalNetwork }
    private val player = LocalPlayer("me", "Me")

    @Test
    fun theChoiceIsReadAtTheStartOfEachSession() {
        val scope = TestScope()
        assertFailsWith<Asked> { factory.host(player, scope) }
        overLocalNetwork = true
        assertFailsWith<Asked> { factory.host(player, scope) }
        assertFailsWith<Asked> { factory.guest(player, scope) }
        overLocalNetwork = false
        assertFailsWith<Asked> { factory.guest(player, scope) }

        assertEquals(listOf("nearby host", "wifi host", "wifi guest", "nearby guest"), calls)
    }

    @Test
    fun bothTransportsAreReleased() {
        factory.release()

        assertEquals(listOf("nearby release", "wifi release"), calls)
    }
}
