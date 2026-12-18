package dev.timurt.simplerecord.library.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.Checkbox
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.ui.TASK_SEEK_LEAD_MS
import dev.timurt.simplerecord.ui.components.PageBar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.components.ConfirmDialog
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.platform.LocalConfiguration
import dev.timurt.simplerecord.tasks.ui.SuggestionRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How many records a topic has and when the latest was. */
data class TopicStat(val records: Int, val lastMs: Long)

/** A record on a topic: its key, when it was, and with whom. */
data class TopicRecord(val key: String, val atMs: Long, val who: String?)

/** From the Mac's summary of the newest summarized record of a topic, made at [atMs]. */
data class TopicSummary(val atMs: Long, val agreed: List<String>, val open: List<String>)

/** Every topic, the busiest lately first, the archived ones after; a tap opens one. */
@Composable
fun TopicsGroup(topics: List<Topic>, stats: Map<String, TopicStat>, onPick: (String) -> Unit) {
    if (topics.isEmpty()) {
        Text(
            stringResource(R.string.topics_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    val ordered = topics.sortedWith(compareBy<Topic> { it.archived }.thenByDescending { stats[it.id]?.lastMs ?: 0L })
    OsGroup(modifier = Modifier.padding(top = 12.dp)) {
        ordered.forEachIndexed { index, topic ->
            if (index > 0) OsDivider(startIndent = 16.dp)
            val stat = stats[topic.id]
            Row(
                Modifier.fillMaxWidth().clickable { onPick(topic.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        topic.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (topic.archived) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        listOfNotNull(
                            pluralStringResource(R.plurals.topic_records_count, stat?.records ?: 0, stat?.records ?: 0),
                            stat?.lastMs?.takeIf { it > 0 }?.let(::whenText),
                            if (topic.archived) stringResource(R.string.topic_archived) else null,
                        ).joinToString(SEP),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** One topic as a page: its menu in the bar, where it stands, who is on it, its tasks and suggestions, then its records. */
@Composable
fun TopicScreen(
    vm: LibraryViewModel,
    id: String,
    onBack: () -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenTranscript: (String) -> Unit,
    onOpenMacRecord: (String) -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val topicStats by vm.topicStats.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val byTranscript by vm.callsByTranscript.collectAsStateWithLifecycle()
    val everyCall by vm.everyCall.collectAsStateWithLifecycle()
    val macOwn by vm.macOwn.collectAsStateWithLifecycle()
    val rows = rememberRowState(vm)
    val topic = topics.firstOrNull { it.id == id }
    if (topic == null) {
        // Deleted here or on the Mac, or merged away.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val keys = recordTopics.filterValues { it.topic == id }.keys
    val calls = everyCall.filter { it.transcriptKey in keys }
    val macs = macOwn.filter { vm.topicKey(it) in keys }
    val records = remember(keys, byTranscript, names, macOwn) { vm.topicRecords(keys) }
    val summary by produceState<TopicSummary?>(null, records.map { it.key }) { value = vm.topicSummary(records.map { it.key }) }
    val topicTasks = tasks.filter { it.key in keys || it.own && it.topic == id }
    val suggested = topicTasks.filter { it.state == Task.State.Suggested }
    val quotes by produceState(emptyMap<String, String>(), suggested.map { it.id }) { value = vm.quotes(suggested) }
    val openTask: (Task) -> Unit = { onOpenNote(it.id) }
    Column(Modifier.fillMaxSize()) {
        PageBar(topic.name, onBack) {
            TopicMenu(
                topic, others = topics.filter { it.id != id && !it.archived },
                onRename = { vm.renameTopic(id, it) }, onArchive = { vm.archiveTopic(id, it) },
                onDelete = { vm.deleteTopic(id); onBack() },
                onMerge = { into -> vm.mergeTopic(id, into); onOpenTopic(into) },
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "topic") {
                TopicHeader(
                    topic, stat = topicStats[id], tasks = topicTasks, contacts = names.values.toSet(), records = records, summary = summary,
                    onPerson = { name, on -> vm.setTopicPerson(id, name, on) },
                    onAccept = vm::acceptTask, onReject = vm::hideTask, onOpenTask = openTask, onDone = { vm.setTaskDone(it, true) }, quotes = quotes,
                )
            }
            recordDays(
                calls, macs, rows,
                onPlay = vm::toggle, onOpen = { onOpenTranscript(it.key) }, onSelect = { onOpenTranscript(it.key) },
                onStop = { vm.player.stop() }, onOpenMac = onOpenMacRecord,
            )
        }
    }
}

/** The topics as a tab, the busiest lately first; a tap opens one. */
@Composable
fun TopicsTab(vm: LibraryViewModel, title: @Composable () -> Unit, contentPadding: PaddingValues, onOpenTopic: (String) -> Unit) {
    val topics by vm.topics.collectAsStateWithLifecycle()
    val topicStats by vm.topicStats.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        item { title() }
        item { TopicsGroup(topics, topicStats, onOpenTopic) }
    }
}

/** A topic's menu: rename, archive, merge into another, delete; each with its own dialog where it needs one. */
@Composable
private fun TopicMenu(
    topic: Topic,
    others: List<Topic>,
    onRename: (String) -> Unit,
    onArchive: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onMerge: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.action_more)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.topic_rename)) }, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, onClick = { menu = false; renaming = true })
            DropdownMenuItem(
                text = { Text(stringResource(if (topic.archived) R.string.topic_unarchive else R.string.topic_archive)) },
                leadingIcon = { Icon(if (topic.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, null) },
                onClick = { menu = false; onArchive(!topic.archived) },
            )
            if (others.isNotEmpty()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.topic_merge)) }, leadingIcon = { Icon(Icons.Rounded.MergeType, null) }, onClick = { menu = false; merging = true })
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.topic_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; deleting = true },
            )
        }
    }
    if (renaming) {
        var text by remember { mutableStateOf(topic.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.topic_rename)) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { renaming = false; onRename(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.topic_delete) + "?", stringResource(R.string.topic_delete_text), stringResource(R.string.action_delete),
            onConfirm = { deleting = false; onDelete() },
            onDismiss = { deleting = false },
        )
    }
    if (merging) {
        AlertDialog(
            onDismissRequest = { merging = false },
            title = { Text(stringResource(R.string.topic_merge_into, topic.name)) },
            text = {
                Column {
                    others.forEach { t ->
                        Text(
                            t.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().clickable { merging = false; onMerge(t.id) }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { merging = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * The top of a topic page: how many records and who is on it (a tap on someone dials them), where it stands, its open
 * tasks, and what its records suggest, to take or turn down. [records] are newest first; [onPerson] adds someone by
 * name or takes them off.
 */
@Composable
private fun TopicHeader(
    topic: Topic,
    stat: TopicStat?,
    tasks: List<Task>,
    contacts: Set<String>,
    records: List<TopicRecord>,
    summary: TopicSummary?,
    onPerson: (name: String, on: Boolean) -> Unit,
    onAccept: (Task) -> Unit,
    onReject: (Task) -> Unit,
    onOpenTask: (Task) -> Unit,
    onDone: (Task) -> Unit,
    quotes: Map<String, String>,
) {
    val context = LocalContext.current
    var allSuggested by remember { mutableStateOf(false) }
    val open = tasks.filter { it.state == Task.State.Accepted && !it.done }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            listOfNotNull(
                pluralStringResource(R.plurals.topic_records_count, stat?.records ?: 0, stat?.records ?: 0),
                if (topic.archived) stringResource(R.string.topic_archived) else null,
            ).joinToString(SEP),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val living = topic.people.filter { !it.deleted }
        val label = { p: Topic.Person -> p.name.ifBlank { p.numbers.firstOrNull().orEmpty() } }
        // A tap on someone with a number opens the dialer with it; the call itself stays the user's.
        People(
            living.map(label).filter(String::isNotBlank), contacts,
            onPick = { picked ->
                living.firstOrNull { label(it) == picked }?.numbers?.firstOrNull()?.let { n ->
                    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n)))) }
                }
            },
        ) { add, remove ->
            add.forEach { onPerson(it, true) }
            remove.forEach { onPerson(it, false) }
        }
        TopicNow(records.firstOrNull(), open, summary)
        OpenTasks(stringResource(R.string.people_mine), open.filter { it.dir != Task.Dir.Theirs }, onOpenTask, onDone)
        OpenTasks(stringResource(R.string.people_theirs), open.filter { it.dir == Task.Dir.Theirs }, onOpenTask, onDone)
        val at = records.associate { it.key to it.atMs }
        val who = records.associate { it.key to it.who }
        val suggested = tasks.filter { it.state == Task.State.Suggested }
            .sortedWith(compareBy<Task> { it.doubt }.thenByDescending { at[it.key] ?: it.dateMs ?: 0L })
        if (suggested.isNotEmpty()) {
            Column {
                Text(
                    stringResource(R.string.topic_suggested_tasks, suggested.size),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp),
                )
                // A long list would push the topic's records out of sight.
                val shown = if (allSuggested) suggested else suggested.take(SUGGESTED_FOLDED)
                shown.forEach { t ->
                    SuggestionRow(t, who[t.key], at[t.key] ?: t.dateMs ?: 0L, onOpen = { onOpenTask(t) }, onAccept = { onAccept(t) }, onReject = { onReject(t) }, quote = quotes[t.id])
                }
                if (suggested.size > SUGGESTED_FOLDED) {
                    TextButton(onClick = { allSuggested = !allSuggested }) {
                        Text(if (allSuggested) stringResource(R.string.topic_fold) else stringResource(R.string.topic_more, suggested.size - SUGGESTED_FOLDED))
                    }
                }
            }
        }
    }
}

/** Where the topic stands: the last talk, the nearest deadline, what sounds done, and the last summary's decisions. */
@Composable
private fun TopicNow(last: TopicRecord?, open: List<Task>, summary: TopicSummary?) {
    val next = open.filter { it.dueDate != null }.minWithOrNull(compareBy<Task>({ it.dueDate }, { it.dueTime }))
    val hints = open.filter { it.doneHint != null }
    if (last == null && next == null && hints.isEmpty() && summary == null) return
    val locale = LocalConfiguration.current.locales[0]
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            last?.let { Text(stringResource(R.string.topic_now_last, listOfNotNull(whenText(it.atMs), it.who).joinToString(", ")), style = MaterialTheme.typography.bodyMedium) }
            next?.let { t ->
                val due = t.dueDate!!
                val overdue = due.isBefore(LocalDate.now())
                Text(
                    stringResource(if (overdue) R.string.topic_now_overdue else R.string.topic_now_next, due.format(DateTimeFormatter.ofPattern("d MMM", locale)), t.what.replaceFirstChar(Char::uppercaseChar)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            hints.forEach {
                Text(stringResource(R.string.topic_now_done_hint, it.what.replaceFirstChar(Char::uppercaseChar)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            summary?.let { s ->
                if (s.agreed.isNotEmpty()) {
                    Text(stringResource(R.string.topic_now_agreed, whenText(s.atMs)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    s.agreed.take(SUMMARY_LINES).forEach { Text("- $it", style = MaterialTheme.typography.bodyMedium) }
                }
                if (s.open.isNotEmpty()) {
                    Text(stringResource(R.string.topic_now_unsettled), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    s.open.take(SUMMARY_LINES).forEach { Text("- $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

/** Open tasks: a tick marks one done, a tap opens the task. */
@Composable
internal fun OpenTasks(heading: String, tasks: List<Task>, onOpen: (Task) -> Unit, onDone: (Task) -> Unit) {
    if (tasks.isEmpty()) return
    Column {
        Text(heading, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
        tasks.forEach { t ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(t) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = false, onCheckedChange = { onDone(t) })
                Text(t.heading.replaceFirstChar(Char::uppercaseChar), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun whenText(ms: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))

private const val SUMMARY_LINES = 4
private const val SUGGESTED_FOLDED = 3

