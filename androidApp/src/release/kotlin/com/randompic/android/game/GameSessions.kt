package com.randompic.android.game

import android.content.Context
import com.randompic.app.SessionFactory
import com.randompic.diagnostics.DiagnosticLog

/** The app's sessions: over Nearby until decision D2 is shipped (#51). The debug twin of this file offers the local Wi-Fi too. */
fun gameSessions(context: Context, diagnostics: DiagnosticLog): SessionFactory = NearbySessionFactory(context, diagnostics)
