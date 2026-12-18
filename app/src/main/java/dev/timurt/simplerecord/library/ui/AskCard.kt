package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.macsync.AskSource
import dev.timurt.simplerecord.macsync.MacSync
import java.text.SimpleDateFormat
import java.util.Date

/** Offers to put the words typed in search to the Mac as a question. */
@Composable
fun AskButton(question: String, onAsk: () -> Unit) {
    TextButton(onClick = onAsk) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
        Text(stringResource(R.string.ask_mac, question), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
    }
}

/** The Mac's answer about past conversations, with the places it comes from; a call can be played from there. */
@Composable
fun AskCard(asked: LibraryViewModel.Asked, canPlay: (AskSource) -> Boolean, onSource: (AskSource) -> Unit) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (asked) {
                is LibraryViewModel.Asked.Thinking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.ask_thinking), style = MaterialTheme.typography.bodyMedium)
                }
                is LibraryViewModel.Asked.Done -> when (val r = asked.result) {
                    MacSync.Ask.Off -> Text(stringResource(R.string.ask_off), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MacSync.Ask.Unavailable -> Text(stringResource(R.string.ask_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is MacSync.Ask.Answer -> {
                        Text(r.text, style = MaterialTheme.typography.bodyLarge)
                        // The places the answer leans on first; the rest the search found too.
                        r.sources.sortedByDescending { it.cited }.take(MAX_SOURCES).forEach { s -> SourceRow(s, canPlay(s)) { onSource(s) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(source: AskSource, playable: Boolean, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val date = source.dateMs?.let { SimpleDateFormat("d MMM", locale).format(Date(it)) }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = playable, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (playable) Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(source.title.takeIf { it.isNotBlank() }, date).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (source.quote.isNotBlank()) {
                Text("«${source.quote}»", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val MAX_SOURCES = 4
