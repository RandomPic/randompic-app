package com.randompic.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.randompic.android.R
import com.randompic.android.ui.theme.LARGE_TEXT_SCALE
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.android.ui.theme.outlinedButtonBorder
import com.randompic.android.ui.theme.outlinedButtonColors
import com.randompic.app.PhotoPreparation
import com.randompic.app.RenewalOffer
import com.randompic.model.GameMode
import com.randompic.model.MIN_PHOTOS_RANGE
import com.randompic.model.MinimumPhotosConstraint
import com.randompic.model.Player
import com.randompic.model.ROUNDS_RANGE
import com.randompic.model.ROUNDS_STEP
import com.randompic.model.totalRounds

/**
 * The lobby: who has joined and where each one is with their photos. Everyone chooses their photos
 * here, in the review; the host picks the mode, sets the photos each player must bring and the rounds
 * to play, and starts the game once [canStart]. Each player shows as choosing their photos until they confirm some, then
 * ready with their count (spec §4): never their photos, nor how many they took out. A player whose
 * confirmed photos are short of the minimum of [currentMode] (decision D1) shows their count in the
 * error color, so the room sees who must add more.
 */
@Composable
fun LobbyScreen(
    players: List<Player>,
    manifestSizes: Map<String, Int>,
    isHost: Boolean,
    currentMode: GameMode,
    modes: List<GameMode>,
    canStart: Boolean,
    /** Opens the review of the photos drawn for this player. */
    onChoosePhotosClicked: () -> Unit,
    onStartGameClicked: () -> Unit,
    onModeChanged: (GameMode) -> Unit,
    onBackClicked: () -> Unit,
    modifier: Modifier = Modifier,
    onMinimumPhotosChanged: (Int) -> Unit = {},
    onRoundsChanged: (Int) -> Unit = {},
    /** Opens this player's photo filters; null hides the button (no gallery access in this build). */
    onFiltersClicked: (() -> Unit)? = null,
    /** False once this player's confirmed photos reach the minimum: only a renewal adds more. */
    canChoosePhotos: Boolean = true,
    /** This player's confirmed photos while they are prepared; null once they are ready. */
    photoPreparation: PhotoPreparation? = null,
    /** The renewal this player is offered, once a third of their photos came up (spec §4). */
    renewalOffer: RenewalOffer? = null,
    onRenewalAccepted: () -> Unit = {},
    onRenewalDeclined: () -> Unit = {},
    /** True for the host after a game, until they invite everyone to add photos (spec §4). */
    canOfferRenewal: Boolean = false,
    /** True once the host invited everyone in this lobby. */
    renewalOfferedToEveryone: Boolean = false,
    onRenewalOfferedToEveryone: () -> Unit = {}
) {
    var showModes by remember { mutableStateOf(false) }
    val minimum = (currentMode.importConstraint as? MinimumPhotosConstraint)?.minCount

    if (showModes) {
        GameModeDialog(
            currentMode = currentMode,
            modes = modes,
            onModeChanged = onModeChanged,
            onDismiss = { showModes = false }
        )
    }

    // As on iOS, the header scrolls with the players: fixed, it would leave the list a sliver of a
    // small screen. At large font sizes the buttons scroll too.
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val header = @Composable {
        LobbyHeader(
            isHost = isHost,
            currentMode = currentMode,
            minimum = minimum,
            onBackClicked = onBackClicked,
            onModesClicked = { showModes = true },
            onMinimumPhotosChanged = onMinimumPhotosChanged,
            onRoundsChanged = onRoundsChanged
        )
    }
    val actions = @Composable {
        LobbyActions(
            isHost = isHost,
            canStart = canStart,
            canChoosePhotos = canChoosePhotos,
            photoPreparation = photoPreparation,
            renewalOffer = renewalOffer,
            onRenewalAccepted = onRenewalAccepted,
            onRenewalDeclined = onRenewalDeclined,
            onChoosePhotosClicked = onChoosePhotosClicked,
            onStartGameClicked = onStartGameClicked,
            onFiltersClicked = onFiltersClicked,
            inviteEveryone = {
                // One question at a time: with the host's own renewal, a small screen would hide the players.
                if (renewalOffer == null && (canOfferRenewal || renewalOfferedToEveryone)) {
                    InviteEveryoneButton(invited = renewalOfferedToEveryone, onClick = onRenewalOfferedToEveryone)
                }
            }
        )
    }

    ScreenBackground(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { header() }
                items(players, key = { it.id }) { player ->
                    // Keyed on the player, so a recycled row does not replay the entrance.
                    var isVisible by remember(player.id) { mutableStateOf(false) }
                    LaunchedEffect(player.id) { isVisible = true }
                    AnimatedVisibility(
                        visible = isVisible,
                        enter = fadeIn(tween(400)) + slideInVertically(tween(400)) { it / 2 }
                    ) {
                        val confirmed = manifestSizes[player.id]?.takeIf { it > 0 }
                        PlayerRow(
                            name = player.displayName,
                            confirmed = confirmed,
                            isShort = confirmed != null && minimum != null && confirmed < minimum
                        )
                    }
                }
                if (largeText) item { actions() }
            }

            if (!largeText) {
                Spacer(Modifier.height(24.dp))
                actions()
            }
        }
    }
}

/** Leave, the mode, the title, and the host's settings: the minimum of photos and the rounds. */
@Composable
private fun LobbyHeader(
    isHost: Boolean,
    currentMode: GameMode,
    minimum: Int?,
    onBackClicked: () -> Unit,
    onModesClicked: () -> Unit,
    onMinimumPhotosChanged: (Int) -> Unit,
    onRoundsChanged: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val rounds = currentMode.totalRounds
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBackClicked, modifier = Modifier.testTag(TestTags.LEAVE)) {
                Text(stringResource(R.string.leave), color = colors.onBackground)
            }
            if (isHost) {
                TextButton(onClick = onModesClicked) {
                    Text(stringResource(R.string.mode_button, modeLabel(currentMode)), color = colors.secondary)
                }
            } else {
                Text(
                    text = modeLabel(currentMode),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Text(
            text = stringResource(R.string.session_lobby),
            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
            color = colors.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
        )
        Text(
            text = stringResource(R.string.waiting_for_players),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        if (minimum != null) MinimumPhotosRow(minimum, isHost, onMinimumPhotosChanged)
        if (rounds != null) RoundsRow(rounds, isHost, onRoundsChanged)
        Spacer(Modifier.height(if (minimum == null && rounds == null) 24.dp else 16.dp))
    }
}

/**
 * The renewal offer, choosing the photos and how far their preparation is, their filters, and the
 * host's start (or what the guests wait for).
 */
@Composable
private fun LobbyActions(
    isHost: Boolean,
    canStart: Boolean,
    canChoosePhotos: Boolean,
    photoPreparation: PhotoPreparation?,
    renewalOffer: RenewalOffer?,
    onRenewalAccepted: () -> Unit,
    onRenewalDeclined: () -> Unit,
    onChoosePhotosClicked: () -> Unit,
    onStartGameClicked: () -> Unit,
    onFiltersClicked: (() -> Unit)?,
    /** The host's invitation to everyone to add photos, or nothing. */
    inviteEveryone: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        renewalOffer?.let { RenewalCard(it, onRenewalAccepted, onRenewalDeclined) }
        photoPreparation?.let { PreparationProgress(it) }
        OutlinedButton(
            onClick = onChoosePhotosClicked,
            enabled = canChoosePhotos,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)),
            colors = outlinedButtonColors(),
            border = outlinedButtonBorder(enabled = canChoosePhotos)
        ) {
            Text(
                // Not ready while they are prepared: the button only waits.
                text = stringResource(
                    if (canChoosePhotos || photoPreparation != null) R.string.choose_photos else R.string.photos_chosen
                ),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                textAlign = TextAlign.Center
            )
        }

        if (onFiltersClicked != null) {
            TextButton(onClick = onFiltersClicked, modifier = Modifier.testTag(TestTags.FILTERS_BUTTON)) {
                Text(stringResource(R.string.filters_button), color = colors.secondary)
            }
        } else {
            Spacer(Modifier.height(16.dp))
        }

        inviteEveryone()

        if (isHost) {
            Button(
                onClick = onStartGameClicked,
                enabled = canStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)),
                colors = mainButtonColors()
            ) {
                Text(
                    text = stringResource(R.string.start_game),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Text(
                text = stringResource(R.string.host_configuring),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * The host invites every player to add photos (spec §4, issue #208): each one then answers on their
 * own phone. Once sent, it stays in sight, disabled, until the next game.
 */
@Composable
private fun InviteEveryoneButton(invited: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextButton(onClick = onClick, enabled = !invited, modifier = Modifier.testTag(TestTags.INVITE_EVERYONE)) {
        Text(
            text = stringResource(if (invited) R.string.everyone_invited else R.string.invite_everyone),
            color = if (invited) colors.onSurfaceVariant else colors.secondary,
            textAlign = TextAlign.Center
        )
    }
}

/** How many of the confirmed photos are ready (issue #179): TalkBack reads the text and the bar as one. */
@Composable
private fun PreparationProgress(preparation: PhotoPreparation) {
    val fraction = preparation.done.toFloat() / preparation.total
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
            .semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.preparing_photos, preparation.done, preparation.total),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
    }
}

/** How far each tap on − or + moves the host's minimum, within [MIN_PHOTOS_RANGE]. */
private const val MINIMUM_STEP = 10

private val STEP_BUTTON_PADDING = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

@Composable
private fun MinimumPhotosRow(minimum: Int, isHost: Boolean, onMinimumPhotosChanged: (Int) -> Unit) = StepRow(
    label = stringResource(R.string.minimum_photos, minimum),
    value = minimum,
    range = MIN_PHOTOS_RANGE,
    step = MINIMUM_STEP,
    isHost = isHost,
    fewer = StepButton(stringResource(R.string.fewer_photos), TestTags.FEWER_PHOTOS),
    more = StepButton(stringResource(R.string.more_photos), TestTags.MORE_PHOTOS),
    onChanged = onMinimumPhotosChanged
)

@Composable
private fun RoundsRow(rounds: Int, isHost: Boolean, onRoundsChanged: (Int) -> Unit) = StepRow(
    label = stringResource(R.string.rounds, rounds),
    value = rounds,
    range = ROUNDS_RANGE,
    step = ROUNDS_STEP,
    isHost = isHost,
    fewer = StepButton(stringResource(R.string.fewer_rounds), TestTags.FEWER_ROUNDS),
    more = StepButton(stringResource(R.string.more_rounds), TestTags.MORE_ROUNDS),
    onChanged = onRoundsChanged
)

/** What TalkBack reads for a − or a +, and its test tag. */
private class StepButton(val description: String, val tag: String)

/** A setting of the game: the host moves it with − and + within [range], the guests read it. */
@Composable
private fun StepRow(
    label: String,
    value: Int,
    range: IntRange,
    step: Int,
    isHost: Boolean,
    fewer: StepButton,
    more: StepButton,
    onChanged: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (!isHost) {
        Text(text = label, style = MaterialTheme.typography.titleMedium, color = colors.onBackground, textAlign = TextAlign.Center)
        return
    }
    val button = @Composable { sign: String, target: Int, enabled: Boolean, step: StepButton ->
        TextButton(
            onClick = { onChanged(target.coerceIn(range)) },
            enabled = enabled,
            // Narrow buttons that keep a 48 dp touch target, so the label holds on one line.
            modifier = Modifier.widthIn(min = 48.dp).testTag(step.tag).semantics { contentDescription = step.description },
            contentPadding = STEP_BUTTON_PADDING
        ) {
            Text(sign, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics {})
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        button("−", value - step, value > range.first, fewer)
        // Takes what the buttons leave, on several lines at large font sizes, so the + stays in sight.
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false)
        )
        button("+", value + step, value < range.last, more)
    }
}

/**
 * A player of the lobby: choosing their photos while [confirmed] is null, then ready with their
 * count, or their count in the error color while it is short of the minimum.
 */
@Composable
private fun PlayerRow(name: String, confirmed: Int?, isShort: Boolean) {
    val colors = MaterialTheme.colorScheme
    val nameText = @Composable { modifier: Modifier ->
        Text(text = name, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = modifier)
    }
    val statusText = @Composable { modifier: Modifier, align: TextAlign ->
        Text(
            text = when {
                confirmed == null -> stringResource(R.string.player_choosing)
                isShort -> pluralStringResource(R.plurals.photos_imported, confirmed, confirmed)
                else -> stringResource(R.string.player_ready, confirmed)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                confirmed == null -> colors.onSurfaceVariant
                isShort -> colors.error
                else -> colors.secondary
            },
            textAlign = align,
            modifier = modifier
        )
    }
    // At least 64 dp, taller when large text wraps; the content stays centred.
    val padding = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp)
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant)
    ) {
        if (LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) {
            // At large font sizes, side by side, the status would squeeze the name letter by letter.
            Column(modifier = padding, verticalArrangement = Arrangement.Center) {
                nameText(Modifier)
                statusText(Modifier, TextAlign.Start)
            }
        } else {
            Row(modifier = padding, verticalAlignment = Alignment.CenterVertically) {
                nameText(Modifier.weight(1f))
                statusText(Modifier.padding(start = 12.dp), TextAlign.End)
            }
        }
    }
}

/** How many of the player's photos came up, and the offer to add as many new ones (spec §4). */
@Composable
private fun RenewalCard(offer: RenewalOffer, onAccepted: () -> Unit, onDeclined: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag(TestTags.RENEWAL_OFFER),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = pluralStringResource(R.plurals.renewal_offer, offer.shownPhotos, offer.shownPhotos),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface
            )
            // One above the other: side by side, the French labels would not fit on one line.
            Button(onClick = onAccepted, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = mainButtonColors()) {
                Text(
                    text = pluralStringResource(R.plurals.renewal_accept, offer.newPhotos, offer.newPhotos),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
            TextButton(onClick = onDeclined, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.renewal_decline), color = colors.secondary)
            }
        }
    }
}

@Composable
private fun GameModeDialog(
    currentMode: GameMode,
    modes: List<GameMode>,
    onModeChanged: (GameMode) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = stringResource(R.string.game_mode),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                modes.forEach { mode ->
                    // One radio button per row for TalkBack: the row is the control, not the dot.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .selectable(
                                selected = currentMode.name == mode.name,
                                role = Role.RadioButton,
                                onClick = { onModeChanged(mode) }
                            )
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = currentMode.name == mode.name,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = colors.primary,
                                unselectedColor = colors.onSurfaceVariant
                            )
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(text = modeLabel(mode), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                    }
                }
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Button(onClick = onDismiss, colors = mainButtonColors()) {
                        Text(stringResource(R.string.done))
                    }
                }
            }
        }
    }
}
