package com.randompic.transport.probe

import com.randompic.transport.SessionTransport
import com.randompic.transport.tcp.Stoppable
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

/** A [NetworkProbe] for the iOS debug screen (issue #156): main thread, system clock. */
fun iosNetworkProbe(transport: SessionTransport): NetworkProbe =
    NetworkProbe(transport, MainScope()) { (NSDate().timeIntervalSince1970 * 1000).toLong() }

/** Calls [onChange] on the main thread with each state of this probe, the current one first, until stopped. */
fun NetworkProbe.watchState(onChange: (NetworkProbe.State) -> Unit): Stoppable {
    val scope = MainScope()
    scope.launch { state.collect { onChange(it) } }
    return Stoppable { scope.cancel() }
}
