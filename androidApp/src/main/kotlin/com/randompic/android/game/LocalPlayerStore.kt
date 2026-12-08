package com.randompic.android.game

import android.content.Context
import android.os.Build
import java.util.UUID

/** This phone's player: a stable id, generated once, and the name the player types. */
interface LocalPlayerStore {
    val playerId: String
    var displayName: String
}

/** The longest name shown on the other phones' screens. */
const val MAX_DISPLAY_NAME_LENGTH = 24

/** The name to store for [typed], or null to keep the previous one: blank names are ignored. */
fun normalizeDisplayName(typed: String): String? =
    typed.trim().take(MAX_DISPLAY_NAME_LENGTH).takeIf { it.isNotEmpty() }

/**
 * Keeps the player in the app's private preferences, as the prototype did. The id is the only
 * identifier that travels on the wire, so it must not change between sessions.
 */
class SharedPrefsLocalPlayerStore(context: Context) : LocalPlayerStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override val playerId: String = prefs.getString(KEY_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_ID, it).apply() }

    override var displayName: String
        get() = prefs.getString(KEY_NAME, null) ?: Build.MODEL ?: DEFAULT_NAME
        set(value) {
            normalizeDisplayName(value)?.let { prefs.edit().putString(KEY_NAME, it).apply() }
        }

    private companion object {
        const val PREFS = "random_pic_player"
        const val KEY_ID = "player_id"
        const val KEY_NAME = "display_name"
        const val DEFAULT_NAME = "Player"
    }
}
