package com.randompic.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.game.RankedPlayer
import com.randompic.game.RoundAnswer
import com.randompic.game.RoundResult

/**
 * Whose photo it was, whether this player found it, and in a mode with points, what the round gave
 * and the ranking (issue #238). Only the host moves on to the next round.
 */
@Composable
fun RevealScreen(
    mediaUri: String?,
    ownerName: String,
    isHost: Boolean,
    onNextRoundClicked: () -> Unit,
    modifier: Modifier = Modifier,
    roundNumber: Int = 1,
    /** Null in a game that plays every photo. */
    totalRounds: Int? = null,
    /** The way out, once confirmed (issue #235). */
    onLeaveClicked: () -> Unit = {},
    /** How [localPlayerId] did. */
    result: RoundResult? = null,
    localPlayerId: String? = null
) {
    val colors = MaterialTheme.colorScheme
    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundHeader(roundNumber, totalRounds, isHost, onLeaveClicked)
            // The photo fills what the texts leave. With large text, it keeps a size of its own and
            // the page scrolls; the button stays in sight.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .height(IntrinsicSize.Min),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.it_was),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.owner_photo, ownerName),
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.onBackground,
                        textAlign = TextAlign.Center
                    )
                    result?.let { AnswerLine(it, Modifier.padding(top = 8.dp)) }
                    Spacer(Modifier.height(16.dp))
                    // The photo's own height counts for nothing here: only the room it is given does.
                    Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = MIN_PHOTO_HEIGHT)) {
                        RoundPhoto(
                            mediaUri = mediaUri,
                            contentDescription = stringResource(R.string.revealed_photo),
                            modifier = Modifier.matchParentSize()
                        )
                    }
                    if (result != null && result.ranking.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Ranking(result.ranking, localPlayerId)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            HostOnlyButton(isHost, stringResource(R.string.next_round), onNextRoundClicked)
        }
    }
}

private val MIN_PHOTO_HEIGHT = 120.dp

/** The ranking of more players than this has tighter lines. */
private const val MAX_ROOMY_LINES = 4

/** From this text size on, a line of the ranking puts the points under the name. */
private const val LARGE_FONT_SCALE = 1.3f

/** Whether this player found the owner, and the points it gave them. */
@Composable
private fun AnswerLine(result: RoundResult, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (text, color) = when (result.answer) {
        RoundAnswer.RIGHT -> R.string.round_right to colors.secondary
        RoundAnswer.WRONG -> R.string.round_wrong to colors.error
        RoundAnswer.NONE -> R.string.round_no_vote to colors.onSurfaceVariant
    }
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    FlowRow(
        modifier = modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
    ) {
        Text(stringResource(text), style = style, color = color, textAlign = TextAlign.Center)
        result.earned?.let { Text(pluralStringResource(R.plurals.points_earned, it, it), style = style, color = colors.onBackground) }
    }
}

/** Everyone's points so far, best first, with what the round added. */
@Composable
private fun Ranking(ranking: List<RankedPlayer>, localPlayerId: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(8.dp)
    ) {
        val tight = ranking.size > MAX_ROOMY_LINES
        ranking.forEach { RankingLine(it, isLocal = it.playerId == localPlayerId, tight = tight) }
    }
}

/** [tight] fits eight players under the photo of a small phone. */
@Composable
private fun RankingLine(player: RankedPlayer, isLocal: Boolean, tight: Boolean) {
    val colors = MaterialTheme.colorScheme
    val style = (if (tight) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
        .copy(fontWeight = if (isLocal) FontWeight.Bold else FontWeight.Normal)
    val name = @Composable { modifier: Modifier ->
        Text(stringResource(R.string.ranked_player, player.rank, player.name), modifier, style = style, color = colors.onSurface)
    }
    val points = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (player.earned > 0) {
                Text("+${player.earned}", style = style, color = if (isLocal) colors.onPrimaryContainer else colors.secondary)
            }
            Text(
                text = pluralStringResource(R.plurals.points, player.points, player.points),
                style = style.copy(fontWeight = FontWeight.Bold),
                color = colors.onSurface
            )
        }
    }
    val line = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(if (isLocal) colors.primaryContainer else Color.Transparent)
        .padding(horizontal = 8.dp, vertical = if (tight) 2.dp else 4.dp)
        .semantics(mergeDescendants = true) {}
    // Side by side, or one under the other with large text: a long name keeps its whole line.
    if (LocalDensity.current.fontScale < LARGE_FONT_SCALE) {
        Row(line, verticalAlignment = Alignment.CenterVertically) {
            name(Modifier.weight(1f))
            points()
        }
    } else {
        Column(line) {
            name(Modifier)
            points()
        }
    }
}

/** The host's button to move the game on; the guests see that they wait for the host. */
@Composable
internal fun HostOnlyButton(isHost: Boolean, label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (isHost) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(0.8f).heightIn(min = 64.dp).clip(RoundedCornerShape(32.dp)),
            colors = mainButtonColors()
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center
            )
        }
    } else {
        Text(
            text = stringResource(R.string.waiting_for_host),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant
        )
    }
}
