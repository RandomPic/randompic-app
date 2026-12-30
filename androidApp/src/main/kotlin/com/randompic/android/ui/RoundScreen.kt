package com.randompic.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.model.Player

/**
 * A round: the photo, the countdown, and the vote until this player has voted. Every player sees
 * the same screen, the photo's owner included, so it never gives the answer away (spec §1).
 *
 * Until [isOpen], the photo is on its way to the phones: they all show the same waiting screen,
 * whoever already has it (decision D9).
 *
 * [players] are the names the round offers, four at most by default: the vote takes only the
 * room it needs, and the photo gets the rest of the screen.
 */
@Composable
fun RoundScreen(
    mediaUri: String?,
    mediaId: String,
    players: List<Player>,
    hasVoted: Boolean,
    secondsRemaining: Int?,
    onVoteSubmitted: (String) -> Unit,
    modifier: Modifier = Modifier,
    isOpen: Boolean = true,
    roundNumber: Int = 1,
    /** Null in a game that plays every photo. */
    totalRounds: Int? = null,
    /** The host's way to end the game early (issue #234); null for the guests. */
    isHost: Boolean = false,
    onLeaveClicked: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    // A new round starts with no choice.
    var selectedPlayerId by remember(mediaId) { mutableStateOf<String?>(null) }

    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundHeader(roundNumber, totalRounds, isHost, onLeaveClicked)
            RoundPhoto(
                mediaUri = mediaUri,
                contentDescription = stringResource(R.string.round_photo),
                modifier = Modifier.fillMaxWidth().weight(1f),
                visible = isOpen
            )
            Spacer(Modifier.height(16.dp))

            if (!isOpen) {
                // In the countdown's place, so that nothing moves when the round opens.
                Text(
                    text = stringResource(R.string.waiting_for_photo),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
            } else if (secondsRemaining != null) {
                Text(
                    text = pluralStringResource(R.plurals.seconds_left, secondsRemaining, secondsRemaining),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (secondsRemaining <= 5) colors.error else colors.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
            }

            when {
                hasVoted -> WaitingText(stringResource(R.string.vote_submitted), Modifier.padding(vertical = 32.dp))
                else -> {
                    Text(
                        text = stringResource(R.string.whose_photo),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.onBackground,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    // Two names a row; a short list, so no lazy grid that would claim a fixed share.
                    // One group of radio buttons for TalkBack, which says which name is chosen.
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        players.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { player ->
                                    PlayerOption(
                                        name = player.displayName,
                                        isSelected = selectedPlayerId == player.id,
                                        enabled = isOpen,
                                        onClick = { selectedPlayerId = player.id },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                // An odd last name keeps the width of the others.
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { selectedPlayerId?.let(onVoteSubmitted) },
                        enabled = selectedPlayerId != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)),
                        colors = mainButtonColors()
                    ) {
                        Text(
                            text = stringResource(R.string.submit_vote),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center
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
private fun PlayerOption(
    name: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (isSelected) colors.primaryContainer else colors.surfaceVariant,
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
        modifier = modifier
            .clip(shape)
            .border(width = if (isSelected) 2.dp else 0.dp, color = borderColor, shape = shape)
            .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        // At least 64 dp, taller when a large name wraps. Not fillMaxSize: in the screen's column, it
        // would take the height of the photo.
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                ),
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.6f),
                textAlign = TextAlign.Center
            )
        }
    }
}
