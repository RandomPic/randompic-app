package com.randompic.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.NearbySessionFactory
import com.randompic.android.game.ProcessViewModels
import com.randompic.android.game.Role
import com.randompic.android.game.SharedPrefsLocalPlayerStore
import com.randompic.android.media.AndroidMediaPreparer
import com.randompic.android.media.FileAnalysisStore
import com.randompic.android.media.LiteRtPhotoClassifier
import com.randompic.android.simulation.simulatedGames
import com.randompic.android.ui.GameApp
import com.randompic.android.ui.theme.RandomPicTheme

class MainActivity : ComponentActivity() {

    /** Lives as long as the process, not this activity: see [ProcessViewModels]. */
    internal val viewModel: GameViewModel by lazy {
        val factory = viewModelFactory {
            initializer {
                GameViewModel(
                    SharedPrefsLocalPlayerStore(applicationContext),
                    NearbySessionFactory(applicationContext),
                    AndroidMediaPreparer(applicationContext),
                    // Null in release builds (issue #19).
                    simulatedGames(applicationContext),
                    classifier = LiteRtPhotoClassifier(applicationContext),
                    analysisStore = FileAnalysisStore.of(applicationContext)
                )
            }
        }
        ViewModelProvider(ProcessViewModels, factory)[GameViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Restored with a session on record but none alive: the process died in the background.
        if (savedInstanceState?.getBoolean(KEY_IN_SESSION) == true) viewModel.reportSessionLost()
        setContent {
            RandomPicTheme {
                GameApp(viewModel)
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
    }
}
