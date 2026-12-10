package com.randompic.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.game.SimulatedGames

/** Debug builds only (issue #19): hosts a game against 2 to 5 simulated players. */
@Composable
fun SimulatedGameEntry(enabled: Boolean, onStart: (simulatedPlayers: Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 32.dp)) {
        Text(
            text = stringResource(R.string.simulated_game),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (count in SimulatedGames.PLAYER_COUNTS) {
                TextButton(
                    onClick = { onStart(count) },
                    enabled = enabled,
                    modifier = Modifier.testTag(simulatedGameTag(count))
                ) {
                    Text(pluralStringResource(R.plurals.simulated_players, count, count))
                }
            }
        }
    }
}

/** The Compose tests' handle on the button that starts a game against [count] simulated players. */
fun simulatedGameTag(count: Int) = "simulated_game_$count"
