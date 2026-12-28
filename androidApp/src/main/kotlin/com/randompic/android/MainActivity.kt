package com.randompic.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.ProcessViewModels
import com.randompic.app.Role
import com.randompic.android.game.SharedPrefsLocalPlayerStore
import com.randompic.android.game.gameSessions
import com.randompic.android.media.AndroidMediaPreparer
import com.randompic.android.media.FileAnalysisStore
import com.randompic.android.media.LiteRtPhotoClassifier
import com.randompic.android.report.BugReportViewModel
import com.randompic.android.simulation.simulatedGames
import com.randompic.android.ui.GameApp
import com.randompic.android.ui.theme.RandomPicTheme
import com.randompic.app.toReportContext
import com.randompic.diagnostics.ReportRelay
import com.randompic.diagnostics.RingBufferDiagnosticLog

class MainActivity : ComponentActivity() {

    /** Lives as long as the process, not this activity: see [ProcessViewModels]. */
    internal val viewModel: GameViewModel by lazy {
        val factory = viewModelFactory {
            initializer {
                GameViewModel(
                    players,
                    gameSessions(applicationContext, diagnostics),
                    AndroidMediaPreparer(applicationContext),
                    // Null in release builds (issue #19).
                    simulatedGames(applicationContext),
                    classifier = LiteRtPhotoClassifier(applicationContext),
                    analysisStore = FileAnalysisStore.of(applicationContext),
                    diagnostics = diagnostics
                )
            }
        }
        ViewModelProvider(ProcessViewModels, factory)[GameViewModel::class.java]
    }

    private val reports: BugReportViewModel by lazy {
        val factory = viewModelFactory {
            initializer {
                val game = viewModel
                val playerId = players.playerId
                BugReportViewModel(
                    applicationContext,
                    // Given at build time (build.gradle.kts), and absent until the relay is deployed.
                    ReportRelay.of(BuildConfig.REPORT_RELAY_HOST, BuildConfig.REPORT_RELAY_KEY),
                    diagnostics,
                    session = { game.uiState.value.session?.toReportContext(playerId) }
                )
            }
        }
        ViewModelProvider(ProcessViewModels, factory)[BugReportViewModel::class.java]
    }

    private val players by lazy { SharedPrefsLocalPlayerStore(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A player looks at the others more than at the phone: no sleep in the middle of a game, nor
        // while waiting for one (issue #233). Android lifts it when the app is not on screen.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Restored with a session on record but none alive: the process died in the background.
        if (savedInstanceState?.getBoolean(KEY_IN_SESSION) == true) viewModel.reportSessionLost()
        setContent {
            RandomPicTheme {
                GameApp(viewModel, reports.controller)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IN_SESSION, viewModel.uiState.value.role != Role.NONE)
    }

    override fun onDestroy() {
        super.onDestroy()
        // The player left the app (back, or closed from recents): the session ends with it.
        // Destroyed only to be recreated later, the activity keeps the session for its return.
        if (isFinishing && !isChangingConfigurations) ProcessViewModels.clear()
    }

    private companion object {
        const val KEY_IN_SESSION = "randompic.in_session"

        /**
         * What a bug report tells of the games of this process (issue #53), in memory only. Kept
         * when the player leaves the app: they often report a problem on coming back.
         */
        val diagnostics = RingBufferDiagnosticLog()
    }
}
