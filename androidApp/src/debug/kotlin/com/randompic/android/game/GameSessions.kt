package com.randompic.android.game

import android.content.Context
import com.randompic.android.transport.lanSessionTransport
import com.randompic.app.SessionFactory
import com.randompic.app.simulation.SwitchingSessionFactory
import com.randompic.diagnostics.DiagnosticLog

/** Debug builds: over Nearby, as in release, or over the local Wi-Fi once the tester chose it (issue #231). */
fun gameSessions(context: Context, diagnostics: DiagnosticLog): SessionFactory {
    val choice = LocalWifiChoice(context)
    return SwitchingSessionFactory(
        nearby = NearbySessionFactory(context, diagnostics),
        localNetwork = NearbySessionFactory(context, diagnostics, ::lanSessionTransport),
        overLocalNetwork = { choice.chosen }
    )
}

/** The tester's choice of transport, kept between launches. Nearby until they change it. */
class LocalWifiChoice(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("debug_settings", Context.MODE_PRIVATE)

    var chosen: Boolean
        get() = prefs.getBoolean(KEY, false)
        set(value) = prefs.edit().putBoolean(KEY, value).apply()

    private companion object {
        const val KEY = "games_over_local_wifi"
    }
}
