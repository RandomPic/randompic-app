@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.transport.fake

import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/** One event and the virtual time, in milliseconds, at which the collector got it. */
data class TimedEvent(val atMs: Long, val event: TransportEvent)

/**
 * Collects every event of [transport] with its virtual arrival time. Collection is eager: an
 * event is recorded the moment it is emitted, with no need to run the scheduler.
 */
class EventRecorder(scope: TestScope, transport: SessionTransport) {

    private val received = mutableListOf<TimedEvent>()

    val timed: List<TimedEvent> get() = received.toList()

    val events: List<TransportEvent> get() = received.map { it.event }

    inline fun <reified T : TransportEvent> ofType(): List<T> = events.filterIsInstance<T>()

    init {
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
            transport.events.collect { received += TimedEvent(scope.testScheduler.currentTime, it) }
        }
    }
}

/** Runs the handshake from [guest] to the advertising [host], both users confirming the code. */
fun connect(host: FakeTransport, guest: FakeTransport, guestName: String = "Guest") {
    guest.requestConnection(host.endpointId, guestName)
    guest.acceptConnection(host.endpointId)
    host.acceptConnection(guest.endpointId)
}
