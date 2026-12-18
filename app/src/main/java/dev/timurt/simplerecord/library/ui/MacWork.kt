package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R

/**
 * The slow work the Mac does on a record only when asked: a closer look at its suggestions and the summary.
 * [onAsk] gets "review" or "summary" and answers whether the Mac took it; the result comes with the next sync.
 */
@Composable
fun MacWorkRow(hasSummary: Boolean, running: Set<String> = emptySet(), onAsk: (work: String, done: (Boolean) -> Unit) -> Unit) {
    var asked by rememberSaveable { mutableStateOf(setOf<String>()) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val ask = { work: String ->
        onAsk(work) { ok ->
            failed = !ok
            if (ok) asked = asked + work
        }
    }
    val busy = asked + running
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = { ask("review") },
                enabled = "review" !in busy,
                label = { Text(stringResource(R.string.mac_work_review)) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
            )
            if (!hasSummary) {
                AssistChip(
                    onClick = { ask("summary") },
                    enabled = "summary" !in busy,
                    label = { Text(stringResource(R.string.mac_work_summary)) },
                    leadingIcon = { Icon(Icons.Rounded.Notes, null, Modifier.size(18.dp)) },
                )
            }
        }
        when {
            failed -> Text(stringResource(R.string.mac_work_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            busy.isNotEmpty() -> Text(stringResource(R.string.mac_work_queued), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
