package com.randompic.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.randompic.android.R
import com.randompic.game.GameModePresets
import com.randompic.model.GameMode

/**
 * The name of [mode] in the phone's language (issue #52). [GameMode.name] stays the mode's
 * identifier, the same on every phone; an unknown one is shown as it is.
 */
@Composable
fun modeLabel(mode: GameMode): String = when (mode.name) {
    GameModePresets.Casual.name -> stringResource(R.string.mode_casual)
    GameModePresets.Competitive.name -> stringResource(R.string.mode_competitive)
    GameModePresets.Speed.name -> stringResource(R.string.mode_speed)
    GameModePresets.Champion.name -> stringResource(R.string.mode_champion)
    else -> mode.name
}
