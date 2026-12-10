package com.randompic.android.game

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Holds the game's view model for the whole process rather than for one activity (audit B3).
 *
 * An activity's own store is cleared whenever Android destroys the activity for good, which it
 * may do while the player is in the photo picker or another app ("Don't keep activities", low
 * memory). The session, its controllers and its connections then ended mid-game. Here they live
 * until the player leaves the app ([clear], called when the activity finishes) or the process
 * dies.
 */
internal object ProcessViewModels : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    /** Ends the session and releases the radio: the player is done with the app. */
    fun clear() = viewModelStore.clear()
}
