package com.randompic.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.randompic.android.R

/**
 * Above a round and its result: how far the game is, and the way out (issue #235): the host ends the
 * game for everyone, a guest leaves it. Both are asked to confirm. [totalRounds] is null in a game
 * that plays every photo.
 */
@Composable
internal fun RoundHeader(roundNumber: Int, totalRounds: Int?, isHost: Boolean, onLeaveClicked: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (totalRounds == null) {
                stringResource(R.string.round_number, roundNumber)
            } else {
                stringResource(R.string.round_number_of, roundNumber, totalRounds)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onLeaveClicked, modifier = Modifier.testTag(if (isHost) TestTags.END_GAME else TestTags.LEAVE)) {
            Text(stringResource(if (isHost) R.string.end_game_button else R.string.leave), color = colors.secondary)
        }
    }
}

/** Asks before something the players cannot take back. [alternative] is a second way to go on with it. */
@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    alternative: Pair<String, () -> Unit>? = null
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        title = { Text(title, color = colors.onSurface) },
        text = { Text(text, color = colors.onSurfaceVariant) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestTags.CONFIRM)) {
                    Text(confirmLabel, color = colors.error)
                }
                alternative?.let { (label, onClick) ->
                    TextButton(onClick = onClick) { Text(label, color = colors.error) }
                    // Three answers read as a list, the one that changes nothing last.
                    TextButton(onClick = onDismiss) { Text(dismissLabel, color = colors.secondary) }
                }
            }
        },
        dismissButton = if (alternative != null) null else {
            { TextButton(onClick = onDismiss) { Text(dismissLabel, color = colors.secondary) } }
        }
    )
}

/** The host's question before the game ends for everyone: with its scores, or closed at once. */
@Composable
internal fun EndGameDialog(onConfirm: () -> Unit, onLeave: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = stringResource(R.string.end_game_title),
    text = stringResource(R.string.end_game_body),
    confirmLabel = stringResource(R.string.end_game),
    dismissLabel = stringResource(R.string.keep_playing),
    onConfirm = onConfirm,
    onDismiss = onDismiss,
    alternative = stringResource(R.string.leave_and_close) to onLeave
)

/** Before the player leaves the session; the host's leaving closes it for everyone. */
@Composable
internal fun LeaveDialog(isHost: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = stringResource(R.string.leave_title),
    text = stringResource(if (isHost) R.string.leave_body_host else R.string.leave_body_guest),
    confirmLabel = stringResource(R.string.leave),
    dismissLabel = stringResource(R.string.stay),
    onConfirm = onConfirm,
    onDismiss = onDismiss
)
