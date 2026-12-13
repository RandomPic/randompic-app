package com.randompic.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.randompic.android.R
import com.randompic.media.AlbumChoice
import com.randompic.media.AnalysisProgress
import com.randompic.media.AlbumSummary
import com.randompic.media.ImportFilters
import com.randompic.media.ImportPeriod
import com.randompic.media.PhotoCategory

/**
 * The player's free filters, set in the lobby before the game (decision D1, issue #35). Each change
 * applies at once; the folders come from this phone's gallery and are shown only here.
 */
@Composable
fun ImportFiltersDialog(
    filters: ImportFilters,
    albums: List<AlbumSummary>,
    onFiltersChanged: (ImportFilters) -> Unit,
    onDismiss: () -> Unit,
    /** What this phone's classifier can find (issue #36); nothing to offer without one. */
    availableCategories: Set<PhotoCategory> = emptySet(),
    /** Where the analysis of the gallery stands (issue #37); null before it starts. */
    analysis: AnalysisProgress? = null,
    /** Analyzes the gallery again from the start; null hides the analysis settings. */
    onAnalyzeAgain: (() -> Unit)? = null,
    /** Forgets every stored analysis; null hides the analysis settings. */
    onClearAnalysis: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.filters_title), style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                Text(stringResource(R.string.filters_explanation), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)

                Choice(
                    label = stringResource(R.string.filters_screenshots),
                    control = Control.Toggle(filters.excludeScreenshots),
                    onClick = { onFiltersChanged(filters.copy(excludeScreenshots = !filters.excludeScreenshots)) },
                    modifier = Modifier.testTag(TestTags.SCREENSHOTS_SWITCH)
                )
                availableCategories.sortedBy { it.name }.forEach { category ->
                    val excluded = category in filters.excludedCategories
                    Choice(
                        label = stringResource(categoryLabel(category)),
                        control = Control.Toggle(excluded),
                        onClick = { onFiltersChanged(filters.togglingCategory(category)) },
                        modifier = Modifier.testTag(TestTags.category(category))
                    )
                }

                Heading(R.string.filters_period)
                ImportPeriod.entries.forEach { period ->
                    Choice(stringResource(periodLabel(period)), Control.Radio(filters.period == period)) {
                        onFiltersChanged(filters.copy(period = period))
                    }
                }

                Heading(R.string.filters_folders)
                AlbumChoice.entries.forEach { choice ->
                    Choice(stringResource(albumChoiceLabel(choice)), Control.Radio(filters.albumChoice == choice)) {
                        onFiltersChanged(filters.copy(albumChoice = choice))
                    }
                }
                if (filters.albumChoice != AlbumChoice.ALL) {
                    AlbumList(filters, albums, onFiltersChanged)
                }

                if (availableCategories.isNotEmpty() && onAnalyzeAgain != null && onClearAnalysis != null) {
                    AnalysisSettings(analysis, onAnalyzeAgain, onClearAnalysis)
                }

                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = colors.primary)) {
                        Text(stringResource(R.string.done))
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumList(filters: ImportFilters, albums: List<AlbumSummary>, onFiltersChanged: (ImportFilters) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (albums.isEmpty()) {
        Text(stringResource(R.string.filters_no_folders), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        return
    }
    if (filters.albumChoice == AlbumChoice.ONLY && filters.chosenAlbums.none { chosen -> albums.any { it.name == chosen } }) {
        Text(stringResource(R.string.filters_choose_a_folder), style = MaterialTheme.typography.bodyMedium, color = colors.error)
    }
    albums.forEach { album ->
        Choice("${album.name} (${album.photoCount})", Control.Check(album.name in filters.chosenAlbums)) {
            onFiltersChanged(filters.togglingAlbum(album.name))
        }
    }
}

/** The stored analysis of the gallery (issue #37): where it stands, start again, or forget it. */
@Composable
private fun AnalysisSettings(analysis: AnalysisProgress?, onAnalyzeAgain: () -> Unit, onClearAnalysis: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Heading(R.string.analysis_title)
    Text(
        analysisStatus(analysis),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.testTag(TestTags.ANALYSIS_STATUS)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onAnalyzeAgain, modifier = Modifier.testTag(TestTags.ANALYZE_AGAIN)) {
            Text(stringResource(R.string.analysis_again))
        }
        TextButton(onClick = onClearAnalysis, modifier = Modifier.testTag(TestTags.CLEAR_ANALYSIS)) {
            Text(stringResource(R.string.analysis_clear))
        }
    }
}

/** What the player reads about where the analysis stands. */
@Composable
private fun analysisStatus(analysis: AnalysisProgress?): String = when {
    analysis == null -> stringResource(R.string.analysis_not_started)
    analysis.classifierFailed -> stringResource(R.string.analysis_failed)
    analysis.done -> stringResource(R.string.analysis_done)
    else -> stringResource(R.string.analysis_running, analysis.analyzed, analysis.toAnalyze)
}

/** [category] left out if it was kept, kept if it was left out. */
internal fun ImportFilters.togglingCategory(category: PhotoCategory): ImportFilters =
    copy(excludedCategories = if (category in excludedCategories) excludedCategories - category else excludedCategories + category)

@StringRes
internal fun categoryLabel(category: PhotoCategory): Int = when (category) {
    PhotoCategory.DOCUMENT -> R.string.filters_documents
    PhotoCategory.SCREEN -> R.string.filters_screens
    PhotoCategory.RECEIPT -> R.string.filters_receipts
    PhotoCategory.WHITEBOARD -> R.string.filters_whiteboards
    else -> R.string.filters_other_category
}

/** [name] chosen if it was not, left out if it was. */
internal fun ImportFilters.togglingAlbum(name: String): ImportFilters =
    copy(chosenAlbums = if (name in chosenAlbums) chosenAlbums - name else chosenAlbums + name)

@StringRes
internal fun periodLabel(period: ImportPeriod): Int = when (period) {
    ImportPeriod.ANY_TIME -> R.string.period_any_time
    ImportPeriod.LAST_MONTH -> R.string.period_last_month
    ImportPeriod.LAST_YEAR -> R.string.period_last_year
    ImportPeriod.LAST_3_YEARS -> R.string.period_last_3_years
}

@StringRes
internal fun albumChoiceLabel(choice: AlbumChoice): Int = when (choice) {
    AlbumChoice.ALL -> R.string.folders_all
    AlbumChoice.ONLY -> R.string.folders_only
    AlbumChoice.EXCEPT -> R.string.folders_except
}

@Composable
private fun Heading(@StringRes text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 8.dp)
    )
}

/** A whole row that toggles: the control in front only shows the state. */
/** The control in front of a row of the filters, with its state. */
private sealed interface Control {
    val on: Boolean

    data class Toggle(override val on: Boolean) : Control
    data class Check(override val on: Boolean) : Control
    data class Radio(override val on: Boolean) : Control
}

@Composable
private fun Choice(label: String, control: Control, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // The whole row is the control, so that TalkBack says its state with its label (issue #52).
    val asControl = when (control) {
        is Control.Toggle -> Modifier.toggleable(control.on, role = Role.Switch) { onClick() }
        is Control.Check -> Modifier.toggleable(control.on, role = Role.Checkbox) { onClick() }
        is Control.Radio -> Modifier.selectable(control.on, role = Role.RadioButton, onClick = onClick)
    }
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(asControl).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (control) {
            is Control.Toggle -> Switch(checked = control.on, onCheckedChange = null)
            is Control.Check -> Checkbox(checked = control.on, onCheckedChange = null)
            is Control.Radio -> RadioButton(selected = control.on, onClick = null)
        }
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}
