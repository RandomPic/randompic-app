package com.randompic.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.SurfaceDisabled
import com.randompic.model.Player

/** A round: the photo, the countdown, and the vote, unless this player owns the photo or has voted. */
@Composable
fun RoundScreen(
    mediaUri: String?,
    mediaId: String,
    players: List<Player>,
    isRoundOwner: Boolean,
    hasVoted: Boolean,
    secondsRemaining: Int?,
    onVoteSubmitted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    // A new round starts with no choice.
    var selectedPlayerId by remember(mediaId) { mutableStateOf<String?>(null) }

    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundPhoto(
                mediaUri = mediaUri,
                contentDescription = stringResource(R.string.round_photo),
                modifier = Modifier.fillMaxWidth().weight(0.55f)
            )
            Spacer(Modifier.height(16.dp))

            if (secondsRemaining != null) {
                Text(
                    text = pluralStringResource(R.plurals.seconds_left, secondsRemaining, secondsRemaining),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (secondsRemaining <= 5) colors.error else colors.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
            }

            when {
                isRoundOwner -> WaitingText(stringResource(R.string.your_photo_waiting), Modifier.weight(0.45f))
                hasVoted -> WaitingText(stringResource(R.string.vote_submitted), Modifier.weight(0.45f))
                else -> {
                    Text(
                        text = stringResource(R.string.whose_photo),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.onBackground
                    )
                    Spacer(Modifier.height(16.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(0.45f)
                    ) {
                        items(players, key = { it.id }) { player ->
                            PlayerOption(
                                name = player.displayName,
                                isSelected = selectedPlayerId == player.id,
                                onClick = { selectedPlayerId = player.id }
                            )
                        }
                    }
                    Button(
                        onClick = { selectedPlayerId?.let(onVoteSubmitted) },
                        enabled = selectedPlayerId != null,
                        modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp)),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            disabledContainerColor = SurfaceDisabled
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.submit_vote),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WaitingText(text: String, modifier: Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text = text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun PlayerOption(name: String, isSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) colors.primary else colors.surfaceVariant,
        animationSpec = tween(300),
        label = "playerOptionContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) colors.secondary else Color.Transparent,
        animationSpec = tween(300),
        label = "playerOptionBorder"
    )
    val shape = RoundedCornerShape(16.dp)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(80.dp)
            .clip(shape)
            .border(width = if (isSelected) 2.dp else 0.dp, color = borderColor, shape = shape)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                ),
                color = colors.onSurface
            )
        }
    }
}
