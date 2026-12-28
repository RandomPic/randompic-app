package com.randompic.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors

/** Whose photo it was. Only the host moves on to the next round. */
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
    /** The host's way to end the game early (issue #234); null for the guests. */
    onEndGameClicked: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            RoundHeader(roundNumber, totalRounds, onEndGameClicked)
            Text(
                text = stringResource(R.string.it_was),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp)
            )
            Text(
                text = stringResource(R.string.owner_photo, ownerName),
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(32.dp))
            RoundPhoto(
                mediaUri = mediaUri,
                contentDescription = stringResource(R.string.revealed_photo),
                modifier = Modifier.fillMaxWidth().weight(0.6f)
            )
            Spacer(Modifier.height(48.dp))
            HostOnlyButton(isHost, stringResource(R.string.next_round), onNextRoundClicked)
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
