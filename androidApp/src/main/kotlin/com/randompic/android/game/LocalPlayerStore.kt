package com.randompic.android.game

import android.content.Context
import com.randompic.model.sanitizeDisplayName
import java.util.UUID

/**
 * This phone's player: a stable id, generated once, and the name the player types. The name is
 * empty until the player chooses one: the phone's model is never used, since it is shown to every
 * phone nearby (audit S9).
 */
interface LocalPlayerStore {
    val playerId: String
    var displayName: String
}

/**
 * Keeps the player in the app's private preferences, as the prototype did. The id is the only
 * identifier that travels on the wire, so it must not change between sessions.
 */
class SharedPrefsLocalPlayerStore(context: Context) : LocalPlayerStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override val playerId: String = prefs.getString(KEY_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_ID, it).apply() }

    override var displayName: String
        get() = prefs.getString(KEY_NAME, null).orEmpty()
        set(value) {
            // A name with nothing to show is ignored: the previous one stays.
            sanitizeDisplayName(value)?.let { prefs.edit().putString(KEY_NAME, it).apply() }
        }

    private companion object {
        const val PREFS = "random_pic_player"
        const val KEY_ID = "player_id"
        const val KEY_NAME = "display_name"
    }
}
