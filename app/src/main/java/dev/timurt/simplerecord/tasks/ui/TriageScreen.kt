package dev.timurt.simplerecord.tasks.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.ui.components.PageBar
import dev.timurt.simplerecord.ui.shortTitle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The suggestions one at a time: what, the words around it, where it was said; into the list, not a task, or later.
 * A topic's come first, then calls, then long meetings, where most are wrong; the ones the Mac doubts after them,
 * and the ones older than two weeks last.
 */
@Composable
fun TriageScreen(vm: LibraryViewModel, onBack: () -> Unit, onOpenCall: (CallEntry, Long?) -> Unit, onOpenMacRecord: (String) -> Unit, onlyKey: String? = null) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val calls by vm.callsByTranscript.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val durations by vm.durations.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val saidAt = { t: Task -> calls[t.key]?.startMs ?: t.dateMs ?: 0L }
    val now = System.currentTimeMillis()
    val old = { t: Task -> now - saidAt(t) > FRESH_MS }
    val rank = { t: Task ->
        when {
            old(t) -> 4
            t.doubt -> 3
            recordTopics[t.key]?.topic != null -> 0
            (durations[t.key] ?: 0L) >= LONG_RECORD_MS -> 2
            else -> 1
        }
    }
    val queue = remember(tasks, recordTopics, durations, calls) {
        tasks.filter { it.state == Task.State.Suggested && !it.done && (onlyKey == null || it.key == onlyKey) }.sortedWith(compareBy<Task>({ rank(it) }, { -saidAt(it) }))
    }
    // Skipped for now: to the end of the queue until the page is left.
    var later by rememberSaveable { mutableStateOf(listOf<String>()) }
    val ordered = queue.filter { it.id !in later } + queue.filter { it.id in later }
    val task = ordered.firstOrNull()
    val quote by produceState<String?>(null, task?.id) { value = task?.let { vm.quotes(listOf(it))[it.id] } }
    val unknown = stringResource(R.string.unknown_number)

    Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.triage_title), onBack)
        if (task == null) {
            Text(
                stringResource(R.string.triage_empty), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp),
            )
            return@Column
        }
        val open = {
            if (task.meeting) onOpenMacRecord(task.key.removePrefix(Task.MEETING)) else calls[task.key]?.let { onOpenCall(it, task.atMs) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.triage_left, ordered.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(onClick = { open() }, shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    recordTopics[task.key]?.topic?.let { id -> topics.firstOrNull { it.id == id } }?.let {
                        Text(stringResource(R.string.triage_topic, it.name), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(task.what.replaceFirstChar(Char::uppercaseChar), style = MaterialTheme.typography.headlineSmall)
                    quote?.let {
                        Text(stringResource(R.string.tasks_quote, it), style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val from = calls[task.key]?.let { displayName(it.info?.number, names, unknown) } ?: task.title?.let(::shortTitle)
                    val promises = (task.person ?: from)?.takeIf { task.dir == Task.Dir.Theirs }?.let { stringResource(R.string.tasks_promises, it) }
                    val said = saidAt(task).takeIf { it > 0 && !task.meeting }
                        ?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", locale)) }
                    Text(
                        listOfNotNull(promises, from.takeIf { promises == null || task.person != it }, said).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (task.doubt) Text(stringResource(R.string.triage_doubt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    if (old(task)) Text(stringResource(R.string.triage_old), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { vm.hideTask(task) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.triage_reject)) }
                Button(onClick = { vm.acceptTask(task) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.tasks_accept)) }
            }
            if (ordered.size > 1) TextButton(onClick = { later = later + task.id }) { Text(stringResource(R.string.triage_later)) }
        }
    }
}
