package com.randompic.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.randompic.android.R
import com.randompic.android.ui.theme.ScreenBackground
import com.randompic.licenses.EmbeddedNotice
import com.randompic.licenses.OpenSourceNotices
import com.randompic.licenses.ShippedLibrary

/**
 * The open source licenses (issue #142): every library the app ships, with its licenses, then the
 * notices of the code that libraries embed. A tap shows the text; back returns to the list.
 *
 * [licenseText] gives the text of a license from its identifier, or null for a license the app does
 * not carry, such as Google's terms for the Play services, which the screen names with their address.
 */
@Composable
fun LicensesScreen(
    notices: OpenSourceNotices,
    licenseText: (String) -> String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // What is open: a library's index, or a notice's after the libraries'; -1 for the list.
    var open by rememberSaveable { mutableIntStateOf(-1) }
    BackHandler { if (open >= 0) open = -1 else onBack() }
    val library = notices.libraries.getOrNull(open)
    val notice = notices.embedded.getOrNull(open - notices.libraries.size)
    when {
        library != null -> LicenseText(
            title = library.name,
            texts = library.licenses.map { license -> license.name to (licenseText(license.id) ?: linkOnly(license.name, license.url)) },
            onBack = { open = -1 },
            modifier = modifier,
        )
        notice != null -> LicenseText(
            title = notice.name,
            texts = listOf(stringResource(R.string.licenses_embedded_in, notice.libraries.joinToString()) to notice.text),
            onBack = { open = -1 },
            modifier = modifier,
        )
        else -> LicensesList(notices, onOpen = { open = it }, onBack = onBack, modifier = modifier)
    }
}

@Composable
private fun linkOnly(name: String, url: String?): String = stringResource(R.string.licenses_link_only, name, url.orEmpty())

@Composable
private fun LicensesList(notices: OpenSourceNotices, onOpen: (Int) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    ScreenBackground(modifier = modifier) {
        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { BackButton(onBack) }
            item { ScreenTitle(stringResource(R.string.licenses_title)) }
            item {
                Text(stringResource(R.string.licenses_intro), style = MaterialTheme.typography.bodyLarge, color = colors.onBackground)
            }
            item { SectionTitle(stringResource(R.string.licenses_libraries)) }
            items(notices.libraries.size) { index ->
                val library = notices.libraries[index]
                LicenseRow(library.name, libraryDetail(library)) { onOpen(index) }
            }
            if (notices.embedded.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.licenses_embedded)) }
                items(notices.embedded.size) { index ->
                    val notice = notices.embedded[index]
                    LicenseRow(notice.name, noticeDetail(notice)) { onOpen(notices.libraries.size + index) }
                }
            }
        }
    }
}

private fun libraryDetail(library: ShippedLibrary): String =
    (listOfNotNull(library.version) + library.licenses.map { it.name }).joinToString(" · ")

@Composable
private fun noticeDetail(notice: EmbeddedNotice): String =
    stringResource(R.string.licenses_embedded_in, notice.libraries.joinToString { it.substringAfter(':') })

@Composable
private fun LicenseRow(name: String, detail: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(R.string.licenses_read), role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(name, style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

/**
 * The text of a license or a notice, a paragraph per item: some are long (LiteRT's notice for its
 * native code is about two million characters), and a list draws only what is on the screen.
 */
@Composable
private fun LicenseText(title: String, texts: List<Pair<String, String>>, onBack: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val sections = texts.map { (heading, text) -> heading to paragraphs(text) }
    ScreenBackground(modifier = modifier) {
        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BackButton(onBack) }
            item { ScreenTitle(title) }
            for ((heading, lines) in sections) {
                item { SectionTitle(heading) }
                items(lines) { paragraph ->
                    Text(paragraph, style = MaterialTheme.typography.bodyMedium, color = colors.onBackground)
                }
            }
        }
    }
}

/**
 * The paragraphs of a license text, each made one line again: the texts come wrapped at about 70
 * characters for a terminal, which a phone's narrower screen would break again mid-line.
 */
internal fun paragraphs(text: String): List<String> =
    text.split(Regex("\n\\s*\n")).map { it.trim().replace(Regex("\\s*\n\\s*"), " ") }.filter(String::isNotEmpty)

@Composable
internal fun BackButton(onBack: () -> Unit) {
    TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.back), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
internal fun ScreenTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
}
