package com.randompic.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.game.ranking
import com.randompic.model.Player

/** The end of the game: players ranked by score, or just listed when the mode keeps no score. */
@Composable
fun ScoreScreen(
    scores: Map<String, Int>,
    players: List<Player>,
    isHost: Boolean,
    showScores: Boolean,
    onReturnToLobbyClicked: () -> Unit,
    modifier: Modifier = Modifier,
    onLeaveClicked: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val ranked = remember(players, scores) { ranking(players, scores) }

    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            TextButton(onClick = onLeaveClicked, modifier = Modifier.align(Alignment.Start).testTag(TestTags.LEAVE)) {
                Text(stringResource(R.string.leave), color = colors.onBackground)
            }
            Text(
                text = stringResource(R.string.final_scores),
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 32.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(ranked, key = { _, player -> player.playerId }) { index, player ->
                    var isVisible by remember(player.playerId) { mutableStateOf(false) }
                    LaunchedEffect(player.playerId) { isVisible = true }
                    AnimatedVisibility(
                        visible = isVisible,
                        enter = fadeIn(tween(500, delayMillis = index * 150)) +
                            slideInVertically(tween(500, delayMillis = index * 150)) { it / 2 }
                    ) {
                        ScoreRow(
                            // Without points, the numbers only count the players.
                            position = if (showScores) player.rank else index + 1,
                            name = player.name,
                            score = player.points,
                            // Casual keeps no score: a "0 pts" leaderboard would mislead.
                            showScore = showScores,
                            highlighted = showScores && player.rank == 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
            HostOnlyButton(isHost, stringResource(R.string.return_to_lobby), onReturnToLobbyClicked)
        }
    }
}

@Composable
private fun ScoreRow(position: Int, name: String, score: Int, showScore: Boolean, highlighted: Boolean) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = if (highlighted) colors.primaryContainer else colors.surfaceVariant)
    ) {
        // At least 72 dp, taller when large text wraps; the content stays centred.
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.ranked_player, position, name),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (showScore) {
                Text(
                    text = pluralStringResource(R.plurals.points, score, score),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(start = 12.dp),
                    color = if (highlighted) colors.onPrimaryContainer else colors.secondary
                )
            }
        }
    }
}
