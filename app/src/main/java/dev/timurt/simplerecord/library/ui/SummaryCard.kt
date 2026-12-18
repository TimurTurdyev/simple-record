package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.text.SearchText
import dev.timurt.simplerecord.core.text.TranscriptSearch
import dev.timurt.simplerecord.macsync.summaryParts
import dev.timurt.simplerecord.macsync.summarySection
import dev.timurt.simplerecord.macsync.summaryTimes
import dev.timurt.simplerecord.ui.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Mac's summary; decisions and open questions get the time they were said in [transcript], a tap plays from there.
 * The retelling is the point and stays open; open questions are right far less often than decisions and wait for a tap,
 * as on the Mac.
 */
@Composable
internal fun SummaryCard(summary: String, transcript: List<TranscriptSearch.Piece> = emptyList(), onSeek: ((Long) -> Unit)? = null) {
    val times by produceState(emptyMap<String, Long>(), summary, transcript, onSeek != null) {
        if (onSeek != null && transcript.isNotEmpty()) value = withContext(Dispatchers.Default) { summaryTimes(summary, transcript) }
    }
    val parts = remember(summary) { summaryParts(summary) }
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (parts.any { it.first.lowercase() in KNOWN }) Folded(summary, parts, times, onSeek) else Flat(summary, times, onSeek)
        }
    }
}

@Composable
private fun Folded(summary: String, parts: List<Pair<String, List<String>>>, times: Map<String, Long>, onSeek: ((Long) -> Unit)?) {
    var allAgreed by rememberSaveable { mutableStateOf(false) }
    var maybeShown by rememberSaveable { mutableStateOf(false) }
    var openShown by rememberSaveable { mutableStateOf(false) }
    var restShown by rememberSaveable { mutableStateOf(false) }
    val told = parts.filter { (it.first.equals(SHORT, ignoreCase = true) || it.first.equals(RETOLD, ignoreCase = true)) && it.second.isNotEmpty() }
    val agreed = summarySection(summary, AGREED)
    val rejected = summarySection(summary, REJECTED)
    val maybe = summarySection(summary, MAYBE_AGREED)
    val open = summarySection(summary, OPEN)
    val rest = parts.filter { it.first.lowercase() !in KNOWN && it.second.isNotEmpty() }
    told.forEachIndexed { i, (title, lines) ->
        Heading(title, first = i == 0)
        lines.forEach { Line(it, times, onSeek) }
    }
    if (agreed.isNotEmpty()) {
        Heading(AGREED, first = told.isEmpty())
        (if (allAgreed) agreed else agreed.take(SHOWN)).forEach { Item(it, times[SearchText.normalize(it)], onSeek) }
        if (agreed.size > SHOWN) {
            val label = if (allAgreed) stringResource(R.string.summary_less) else stringResource(R.string.summary_more, agreed.size - SHOWN)
            Fold(label, allAgreed) { allAgreed = !allAgreed }
        }
    }
    if (rejected.isNotEmpty()) {
        Heading(REJECTED, first = told.isEmpty() && agreed.isEmpty())
        rejected.forEach { Item(it, times[SearchText.normalize(it)], onSeek) }
    }
    // Decisions a second run of the Mac did not repeat: right only every other time, so they wait for a tap.
    if (maybe.isNotEmpty()) {
        Fold(stringResource(R.string.summary_maybe_agreed, maybe.size), maybeShown, note = stringResource(R.string.summary_open_note)) { maybeShown = !maybeShown }
        if (maybeShown) maybe.forEach { Item(it, times[SearchText.normalize(it)], onSeek) }
    }
    if (open.isNotEmpty()) {
        Fold(stringResource(R.string.summary_open, open.size), openShown, note = stringResource(R.string.summary_open_note)) { openShown = !openShown }
        if (openShown) open.forEach { Item(it, times[SearchText.normalize(it)], onSeek) }
    }
    if (rest.isNotEmpty()) {
        // Usually only "Цифры"; the fold is named by what it holds.
        Fold(rest.joinToString(", ") { it.first }, restShown) { restShown = !restShown }
        if (restShown) {
            rest.forEach { (title, lines) ->
                if (rest.size > 1) Heading(title)
                lines.forEach { Line(it, times, onSeek) }
            }
        }
    }
}

/** A summary without the Mac's sections, line by line as written. */
@Composable
private fun Flat(summary: String, times: Map<String, Long>, onSeek: ((Long) -> Unit)?) {
    // The Mac writes the summary in Markdown: headers, lists, bold. A header of its own replaces ours.
    val lines = summary.lines().map(String::trim).filter(String::isNotEmpty)
    if (lines.none { it.startsWith("#") }) Heading(stringResource(R.string.mac_summary), first = true)
    lines.forEachIndexed { i, line ->
        if (line.startsWith("#")) Heading(line.replace("**", "").trimStart('#').trim(), first = i == 0) else Line(line, times, onSeek)
    }
}

@Composable
private fun Heading(text: String, first: Boolean = false) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = if (first) Modifier else Modifier.padding(top = 6.dp))
}

@Composable
private fun Line(line: String, times: Map<String, Long>, onSeek: ((Long) -> Unit)?) {
    val text = line.replace("**", "").replace("__", "")
    val stamp = STAMP.matchEntire(text)
    when {
        text.startsWith("- ") || text.startsWith("* ") -> Item(text.drop(2), times[SearchText.normalize(text.drop(2))], onSeek)
        stamp != null -> Paragraph(stamp.groupValues[2], clockMs(stamp.groupValues[1]), onSeek)
        else -> Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A paragraph of the retelling that starts with its time, "[12:34] ...": a tap plays the talk from there. */
@Composable
private fun Paragraph(text: String, atMs: Long, onSeek: ((Long) -> Unit)?) {
    Row(Modifier.fillMaxWidth().then(if (onSeek != null) Modifier.clickable { onSeek(atMs) } else Modifier), verticalAlignment = Alignment.Top) {
        Text(
            formatDuration(atMs),
            style = MaterialTheme.typography.labelLarge,
            color = if (onSeek != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp, top = 1.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

private fun clockMs(clock: String): Long = clock.split(":").fold(0L) { total, part -> total * 60 + part.toLong() } * 1000

/** A list line; with the place it was said, a tap plays from a moment before it. */
@Composable
private fun Item(text: String, atMs: Long?, onSeek: ((Long) -> Unit)?) {
    if (atMs == null || onSeek == null) {
        Text("\u2022 $text", style = MaterialTheme.typography.bodyMedium)
        return
    }
    Row(Modifier.fillMaxWidth().clickable { onSeek((atMs - LEAD_MS).coerceAtLeast(0)) }, verticalAlignment = Alignment.Top) {
        Text("\u2022 $text", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            formatDuration(atMs),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 1.dp),
        )
    }
}

@Composable
private fun Fold(label: String, open: Boolean, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        // One text, so a long note wraps under the label instead of standing in a column of its own.
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(
            buildAnnotatedString {
                append(label)
                note?.let { withStyle(SpanStyle(color = muted)) { append(", $it") } }
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

private const val SHORT = "Коротко"
private const val RETOLD = "Пересказ"
private const val AGREED = "Договорились"
private const val REJECTED = "Решили не делать"
private const val MAYBE_AGREED = "Возможно, договорились"
private const val OPEN = "Не решили"
private val KNOWN = setOf(SHORT, RETOLD, AGREED, REJECTED, MAYBE_AGREED, OPEN).map { it.lowercase() }.toSet()
private val STAMP = Regex("""^\[(\d{1,2}(?::\d{2}){1,2})]\s+(.+)$""")
private const val SHOWN = 5
private const val LEAD_MS = 1000L
