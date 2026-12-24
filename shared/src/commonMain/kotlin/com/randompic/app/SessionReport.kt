package com.randompic.app

import com.randompic.diagnostics.DiagnosticEvent
import com.randompic.diagnostics.DiagnosticLog
import com.randompic.diagnostics.ModeKind
import com.randompic.diagnostics.Role as ReportRole
import com.randompic.diagnostics.SessionContext
import com.randompic.diagnostics.SessionStateKind
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode
import com.randompic.model.Session
import com.randompic.model.SessionState

/**
 * The shape of the session for a bug report: numbers and enums only. This is where personal data
 * would otherwise come in: a [Session] holds the players' names, ids, connections and media ids.
 */
fun Session.toReportContext(localPlayerId: String) = SessionContext(
    role = reportRole(localPlayerId),
    playerCount = players.size,
    mode = mode.reportKind(),
    roundNumber = roundNumber,
    state = when (state) {
        SessionState.LOBBY -> SessionStateKind.LOBBY
        SessionState.IN_ROUND -> SessionStateKind.IN_ROUND
        SessionState.REVEAL -> SessionStateKind.REVEAL
        SessionState.ENDED -> SessionStateKind.ENDED
    },
    poolSize = pickPool.size
)

private fun Session.reportRole(localPlayerId: String) = if (hostId == localPlayerId) ReportRole.HOST else ReportRole.CLIENT

/** The preset, never the name itself: another app version could send any text. */
private fun GameMode.reportKind(): ModeKind = when (name) {
    GameModePresets.Casual.name -> ModeKind.CASUAL
    GameModePresets.Competitive.name -> ModeKind.COMPETITIVE
    GameModePresets.Speed.name -> ModeKind.SPEED
    GameModePresets.Champion.name -> ModeKind.CHAMPION
    else -> ModeKind.UNKNOWN
}

/** Records in [log] each game this phone plays, as host or guest: its start and its end. */
internal class GameDiagnostics(private val log: DiagnosticLog, private val localPlayerId: String) {
    /** The round the current game has reached, or null outside a game. */
    private var round: Int? = null

    fun note(session: Session?) {
        if (session?.state != SessionState.IN_ROUND && session?.state != SessionState.REVEAL) return ended()
        if (round == null) {
            log.record { at -> DiagnosticEvent.SessionStarted(at, session.reportRole(localPlayerId), session.mode.reportKind()) }
        }
        round = session.roundNumber
    }

    /** The game is over, or the player left it. */
    fun ended() {
        round?.let { played -> log.record { at -> DiagnosticEvent.SessionEnded(at, roundsPlayed = played) } }
        round = null
    }
}
