package com.randompic.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.android.ui.theme.outlinedButtonBorder
import com.randompic.android.ui.theme.outlinedButtonColors
import com.randompic.transport.DiscoveredEndpoint

/**
 * The first screen: the player's name, then host or join. While joining, it lists the hosts found
 * nearby, or says it is waiting for the host once one is chosen.
 */
@Composable
fun StartScreen(
    displayName: String,
    discovering: Boolean,
    connecting: Boolean,
    endpoints: List<DiscoveredEndpoint>,
    onNameChanged: (String) -> Unit,
    onHostClicked: () -> Unit,
    onJoinClicked: () -> Unit,
    /** Stops the search, or gives up the connection under way. */
    onCancelJoinClicked: () -> Unit,
    onEndpointSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Shown under the host and join buttons: the debug build's simulated game (issue #19). */
    extraActions: @Composable () -> Unit = {},
    /** Opens the open source licenses (issue #142). */
    onLicensesClicked: () -> Unit = {},
    /** Opens the bug report (issue #53); null in an app that cannot send one. */
    onReportClicked: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme

    ScreenBackground(modifier = modifier) {
        Column(
            // With large text the buttons and the links are taller than the screen. The list of the
            // games found scrolls by itself.
            modifier = Modifier.fillMaxSize().then(if (discovering) Modifier else Modifier.verticalScroll(rememberScrollState())),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                text = stringResource(R.string.app_tagline),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 48.dp)
            )

            when {
                connecting -> {
                    CircularProgressIndicator(color = colors.primary)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.connecting),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        textAlign = TextAlign.Center
                    )
                    CancelButton(onCancelJoinClicked)
                }

                discovering -> {
                    Text(
                        text = stringResource(R.string.looking_for_games),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                    if (endpoints.isEmpty()) {
                        CircularProgressIndicator(color = colors.primary)
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(0.9f).weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(endpoints, key = { it.endpointId }) { endpoint ->
                                EndpointRow(endpoint.endpointName) { onEndpointSelected(endpoint.endpointId) }
                            }
                        }
                    }
                    CancelButton(onCancelJoinClicked)
                }

                else -> {
                    // Keyed on the stored name, so a name the store refused (blank) comes back.
                    var name by remember(displayName) { mutableStateOf(displayName) }
                    // First launch: no game before the player has chosen a name (audit S9).
                    val hasName = displayName.isNotEmpty()
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            onNameChanged(it)
                        },
                        label = { Text(stringResource(R.string.your_name)) },
                        supportingText = if (hasName) null else {
                            { Text(stringResource(R.string.choose_name_first)) }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(0.8f).padding(bottom = 32.dp).testTag(TestTags.NAME_FIELD),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = colors.onSurface,
                            unfocusedTextColor = colors.onSurface,
                            focusedBorderColor = colors.primary,
                            unfocusedBorderColor = colors.outline,
                            focusedLabelColor = colors.primary,
                            unfocusedLabelColor = colors.onSurfaceVariant
                        )
                    )
                    Button(
                        onClick = onHostClicked,
                        enabled = hasName,
                        modifier = Modifier.fillMaxWidth(0.8f).heightIn(min = 64.dp).clip(RoundedCornerShape(32.dp)),
                        colors = mainButtonColors()
                    ) {
                        Text(
                            text = stringResource(R.string.host_game),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(
                        onClick = onJoinClicked,
                        enabled = hasName,
                        modifier = Modifier.fillMaxWidth(0.8f).heightIn(min = 64.dp).clip(RoundedCornerShape(32.dp)),
                        colors = outlinedButtonColors(),
                        border = outlinedButtonBorder(enabled = hasName)
                    ) {
                        Text(
                            text = stringResource(R.string.join_game),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center
                        )
                    }
                    extraActions()
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = onLicensesClicked, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.licenses_title), color = colors.onSurfaceVariant)
                    }
                    if (onReportClicked != null) {
                        TextButton(onClick = onReportClicked, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.report_title), color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    Spacer(Modifier.height(32.dp))
    TextButton(onClick = onClick) {
        Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EndpointRow(name: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant)
    ) {
        // At least 64 dp, taller when large text wraps; the name stays centred.
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(text = name, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        }
    }
}
