package com.randompic.android.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.android.ui.theme.mainButtonColors
import com.randompic.app.BugReportController
import com.randompic.app.BugReportUiState
import com.randompic.app.ReportStep
import com.randompic.diagnostics.ReportCategory
import com.randompic.diagnostics.reportBlocks

/**
 * Reporting a bug (issue #53): the player says what they were doing and what happened, reads the
 * exact text that would leave the phone, then sends it. Back goes from that text to the description,
 * then [onBack].
 */
@Composable
fun BugReportScreen(state: BugReportUiState, reports: BugReportController, onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler { if (state.step == ReportStep.CHECKING) reports.backToWriting() else onBack() }
    ScreenBackground(modifier = modifier) {
        when (state.step) {
            ReportStep.WRITING -> Writing(state, reports, onBack)
            ReportStep.CHECKING -> Checking(state.payload.orEmpty(), reports)
            ReportStep.SENDING -> Outcome(R.string.report_sending, onDone = null)
            ReportStep.SENT -> Outcome(R.string.report_sent, onBack)
            ReportStep.KEPT -> Outcome(R.string.report_kept, onBack)
            ReportStep.REFUSED -> Outcome(R.string.report_refused, onBack)
        }
    }
}

@Composable
private fun Writing(state: BugReportUiState, reports: BugReportController, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Updated at once, where [state] comes a frame later: fast typing would lose letters.
    var description by remember { mutableStateOf(state.description) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BackButton(onBack)
        ScreenTitle(stringResource(R.string.report_title))
        SectionTitle(stringResource(R.string.report_doing))
        Column(Modifier.selectableGroup()) {
            ReportCategory.entries.forEach { category ->
                Choice(
                    label = stringResource(reportCategoryLabel(category)),
                    control = Control.Radio(state.category == category),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { reports.chooseCategory(category) }
            }
        }
        OutlinedTextField(
            value = description,
            onValueChange = {
                reports.describe(it)
                description = reports.uiState.value.description
            },
            label = { Text(stringResource(R.string.report_description)) },
            supportingText = { Text(stringResource(R.string.report_description_note)) },
            minLines = 3,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(TestTags.REPORT_DESCRIPTION),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.onSurface,
                unfocusedTextColor = colors.onSurface,
                focusedBorderColor = colors.primary,
                unfocusedBorderColor = colors.outline,
                focusedLabelColor = colors.primary,
                unfocusedLabelColor = colors.onSurfaceVariant
            )
        )
        MainButton(R.string.report_check, enabled = state.canCheck, onClick = reports::check)
    }
}

/** All of [payload], as it would be sent; the button stays in reach, however long the text is. */
@Composable
private fun Checking(payload: String, reports: BugReportController) {
    val colors = MaterialTheme.colorScheme
    val blocks = remember(payload) { reportBlocks(payload) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag(TestTags.REPORT_PAYLOAD)) {
            item { BackButton(reports::backToWriting) }
            item { ScreenTitle(stringResource(R.string.report_check_title)) }
            item {
                Text(
                    stringResource(R.string.report_check_note),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onBackground,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
            items(blocks) { block ->
                Text(
                    block,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = colors.onBackground
                )
            }
        }
        MainButton(R.string.report_send, onClick = reports::send)
    }
}

/** What became of the report; nothing to tap while it is on its way ([onDone] null). */
@Composable
private fun Outcome(@StringRes text: Int, onDone: (() -> Unit)?) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)
    ) {
        if (onDone == null) CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(text),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            // TalkBack says it when it comes: the player tapped nothing to get here.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (onDone != null) {
            TextButton(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
private fun MainButton(@StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(28.dp),
        colors = mainButtonColors()
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center
        )
    }
}

@StringRes
private fun reportCategoryLabel(category: ReportCategory): Int = when (category) {
    ReportCategory.HOSTING -> R.string.report_hosting
    ReportCategory.JOINING -> R.string.report_joining
    ReportCategory.IMPORTING -> R.string.report_importing
    ReportCategory.VOTING -> R.string.report_voting
    ReportCategory.REVEAL -> R.string.report_reveal
    ReportCategory.OTHER -> R.string.report_other
}
