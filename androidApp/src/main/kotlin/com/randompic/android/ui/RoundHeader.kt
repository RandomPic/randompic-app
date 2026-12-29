package com.randompic.android.ui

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
 * Above a round and its result: how far the game is, and for the host the way to end it early
 * (issue #234). [totalRounds] is null in a game that plays every photo; [onEndGameClicked] is null
 * for the guests.
 */
@Composable
internal fun RoundHeader(roundNumber: Int, totalRounds: Int?, onEndGameClicked: (() -> Unit)?) {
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
        if (onEndGameClicked != null) {
            TextButton(onClick = onEndGameClicked, modifier = Modifier.testTag(TestTags.END_GAME)) {
                Text(stringResource(R.string.end_game_button), color = colors.secondary)
            }
        }
    }
}

/** Asks before something the players cannot take back. */
@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        title = { Text(title, color = colors.onSurface) },
        text = { Text(text, color = colors.onSurfaceVariant) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestTags.CONFIRM)) {
                Text(confirmLabel, color = colors.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(dismissLabel, color = colors.secondary) }
        }
    )
}

/** The host's question before the game ends for everyone. */
@Composable
internal fun EndGameDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = stringResource(R.string.end_game_title),
    text = stringResource(R.string.end_game_body),
    confirmLabel = stringResource(R.string.end_game),
    dismissLabel = stringResource(R.string.keep_playing),
    onConfirm = onConfirm,
    onDismiss = onDismiss
)
