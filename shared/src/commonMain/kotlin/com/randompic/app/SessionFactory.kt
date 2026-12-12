package com.randompic.app

import com.randompic.session.ClientSession
import com.randompic.session.HostSession
import com.randompic.session.LocalPlayer
import kotlinx.coroutines.CoroutineScope

/** Makes the session controllers the screens drive, on the app's transport. One session at a time. */
interface SessionFactory {
    /** [scope] runs on the main thread: the controllers are not thread-safe. */
    fun host(player: LocalPlayer, scope: CoroutineScope): HostSession

    fun guest(player: LocalPlayer, scope: CoroutineScope): ClientSession

    /** Releases what the sessions shared, once the screens are gone for good. */
    fun release()
}
