package com.randompic.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.randompic.android.game.GameViewModel
import com.randompic.android.game.NearbySessionFactory
import com.randompic.android.game.SharedPrefsLocalPlayerStore
import com.randompic.android.media.AndroidMediaPreparer
import com.randompic.android.simulation.simulatedGames
import com.randompic.android.ui.GameApp
import com.randompic.android.ui.theme.RandomPicTheme

class MainActivity : ComponentActivity() {

    private val viewModel: GameViewModel by viewModels {
        viewModelFactory {
            initializer {
                GameViewModel(
                    SharedPrefsLocalPlayerStore(applicationContext),
                    NearbySessionFactory(applicationContext),
                    AndroidMediaPreparer(applicationContext),
                    // Null in release builds (issue #19).
                    simulatedGames(applicationContext)
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RandomPicTheme {
                GameApp(viewModel)
            }
        }
    }
}
