package dev.timurt.simplerecord.library.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material3.AssistChip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.ui.TASK_SEEK_LEAD_MS
import dev.timurt.simplerecord.ui.components.PageBar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.data.personOf
import dev.timurt.simplerecord.stats.ui.talkTime
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everyone on the other end of the calls, the latest talked to first; a tap opens that person. */
@Composable
fun PeopleGroup(calls: List<CallEntry>, names: Map<String, String>, onPick: (String) -> Unit) {
    val people = calls.mapNotNull { call -> personOf(call, names)?.let { it to call } }
        .groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { (_, list) -> list.maxOf { it.startMs } }
    OsGroup(modifier = Modifier.padding(top = 12.dp)) {
        people.forEachIndexed { index, (person, list) ->
            if (index > 0) OsDivider(startIndent = 72.dp)
            val name = person.takeIf { it in names.values }
            Row(
                Modifier.fillMaxWidth().clickable { onPick(person) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(name)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title(person, names), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        pluralStringResource(R.plurals.stats_calls_count, list.size, list.size) + SEP + whenText(list.maxOf { it.startMs }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(talkTime(list.sumOf { it.durationMs ?: 0 }), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Everyone the calls were with, as a tab; a tap opens that person. */
@Composable
fun PeopleTab(vm: LibraryViewModel, title: @Composable () -> Unit, contentPadding: PaddingValues, onOpenPerson: (String) -> Unit) {
    val calls by vm.everyCall.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        item { title() }
        item { PeopleGroup(calls, names, onOpenPerson) }
    }
}

/**
 * One person as a page: who, call and note buttons, their topics, the user's notes about them, what is promised
 * either way, then every call and meeting with them.
 */
@Composable
fun PersonScreen(
    vm: LibraryViewModel,
    person: String,
    onBack: () -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenTranscript: (String) -> Unit,
    onOpenMacRecord: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onNewNote: (who: String, numbers: List<String>) -> Unit,
) {
    val everyCall by vm.everyCall.collectAsStateWithLifecycle()
    val macOwn by vm.macOwn.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val byTranscript by vm.callsByTranscript.collectAsStateWithLifecycle()
    val rows = rememberRowState(vm)
    val calls = everyCall.filter { personOf(it, names) == person }
    val macs = remember(person, macOwn, everyCall, names) { vm.macRecordsWith(person) }
    val keys = calls.map { it.transcriptKey }.toSet() + macs.map { vm.topicKey(it) }
    val theirTopics = topics.filter { t -> keys.any { recordTopics[it]?.topic == t.id } }
    val openTask: (Task) -> Unit = { onOpenNote(it.id) }
    val numbers = calls.mapNotNull { it.info?.number }.distinct()
    // A note made on the Mac may name them otherwise; a number they called from is enough.
    val notes = tasks.filter { it.own && (it.who == person || it.numbers.any { n -> n in numbers }) }
    Column(Modifier.fillMaxSize()) {
        PageBar("", onBack)
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "person") {
                PersonHeader(
                    person, calls, names, notes, tasks.filter { !it.own && it.key in keys }, theirTopics, onOpenTopic, openTask,
                    onNewNote = { onNewNote(person, numbers) },
                ) { vm.setTaskDone(it, true) }
            }
            recordDays(
                calls, macs, rows,
                onPlay = vm::toggle, onOpen = { onOpenTranscript(it.key) }, onSelect = { onOpenTranscript(it.key) },
                onStop = { vm.player.stop() }, onOpenMac = onOpenMacRecord,
            )
        }
    }
}

/** The top of a person's page: who, how much was said, call and note buttons, their topics, notes and promises. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonHeader(
    person: String,
    calls: List<CallEntry>,
    names: Map<String, String>,
    notes: List<Task>,
    tasks: List<Task>,
    topics: List<Topic>,
    onOpenTopic: (String) -> Unit,
    onOpenTask: (Task) -> Unit,
    onNewNote: () -> Unit,
    onDone: (Task) -> Unit,
) {
    val context = LocalContext.current
    val open = tasks.filter { it.state == Task.State.Accepted && !it.done }
    val number = calls.maxByOrNull { it.startMs }?.info?.number
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(person.takeIf { it in names.values }, size = 56)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title(person, names), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val numbers = calls.mapNotNull { it.info?.number }.distinct()
                if (person in names.values) {
                    Text(numbers.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (calls.isNotEmpty()) {
            Text(
                listOf(
                    pluralStringResource(R.plurals.stats_calls_count, calls.size, calls.size),
                    talkTime(calls.sumOf { it.durationMs ?: 0 }),
                    stringResource(R.string.people_last, whenText(calls.maxOf { it.startMs })),
                ).joinToString(SEP),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            number?.let { n ->
                FilledTonalButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null))) } }) {
                    Icon(Icons.Rounded.Call, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.people_call))
                }
            }
            OutlinedButton(onClick = onNewNote) {
                Icon(Icons.Rounded.EditNote, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.people_note))
            }
        }
        if (topics.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                topics.forEach { t ->
                    AssistChip(onClick = { onOpenTopic(t.id) }, label = { Text(t.name) }, leadingIcon = { Icon(Icons.Rounded.Label, null, Modifier.size(18.dp)) })
                }
            }
        }
        OpenTasks(stringResource(R.string.people_notes), notes.filter { !it.done }, onOpenTask, onDone)
        OpenTasks(stringResource(R.string.people_mine), open.filter { it.dir != Task.Dir.Theirs }, onOpenTask, onDone)
        OpenTasks(stringResource(R.string.people_theirs), open.filter { it.dir == Task.Dir.Theirs }, onOpenTask, onDone)
    }
}

@Composable
private fun title(person: String, names: Map<String, String>): String =
    if (person in names.values) person else displayName(person, names, stringResource(R.string.unknown_number))

private fun whenText(ms: Long): String = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

