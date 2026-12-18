package dev.timurt.simplerecord.tasks.ui

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.shortTitle
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.library.data.personOf
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.tasks.Checklist
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * The user's tasks, mine or waited for from others: the pinned ones and the freshest suggestions on top; the
 * open ones by day (mine) or by person (theirs); the done ones folded. A tap opens a task as a note.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    vm: LibraryViewModel,
    title: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onTriage: () -> Unit,
    onOpenNote: (String) -> Unit,
    onNewNote: () -> Unit,
) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val calls by vm.callsByTranscript.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    var theirs by rememberSaveable { mutableStateOf(false) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshTasks() }
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val now = System.currentTimeMillis()
    val whenSaid = { t: Task -> calls[t.key]?.startMs ?: t.dateMs ?: 0L }
    val order = compareBy<Task>({ it.dueDate ?: LocalDate.MAX }, { it.dueTime }, { whenSaid(it) })
    val unknown = stringResource(R.string.unknown_number)
    val from = { t: Task -> if (t.own) t.who else calls[t.key]?.let { displayName(it.info?.number, names, unknown) } ?: t.title?.let(::shortTitle) }
    val topicOf = { t: Task -> (if (t.own) t.topic else recordTopics[t.key]?.topic)?.let { id -> topics.firstOrNull { it.id == id } } }
    // A note opened and left empty a moment ago is not a task yet.
    val side = tasks.filter { if (theirs) it.dir == Task.Dir.Theirs else it.dir != Task.Dir.Theirs }.filter { it.heading.isNotEmpty() || it.voices.isNotEmpty() }
    // Suggestions wait in a queue of their own; only the freshest few show here, so the list stays the user's tasks.
    val suggested = side.filter { it.state == Task.State.Suggested && !it.done }
    val fresh = suggested.filter { !it.doubt && now - whenSaid(it) <= FRESH_MS }.sortedByDescending { whenSaid(it) }.take(FRESH_SHOWN)
    val quotes by produceState(emptyMap<String, String>(), fresh.map { it.id }) { value = vm.quotes(fresh) }
    val pinned = side.filter { it.pinned && !it.done }.sortedWith(compareBy<Task>({ it.dueDate ?: LocalDate.MAX }, { -it.updatedMs }))
    val open = side.filter { it.state == Task.State.Accepted && !it.done && !it.pinned }
    val done = side.filter { it.done }.sortedByDescending { it.updatedMs }
    val dayFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)
    val groups: List<Pair<String, List<Task>>> = if (theirs) {
        // Each person's promises together, whoever promised most recently first.
        open.groupBy { it.person ?: from(it) ?: unknown }.entries
            .sortedByDescending { (_, list) -> list.maxOf(whenSaid) }
            .map { (who, list) -> who to list.sortedWith(order) }
    } else {
        buildList {
            add(stringResource(R.string.tasks_overdue) to open.filter { it.dueDate != null && it.dueDate < today }.sortedWith(order))
            add(stringResource(R.string.tasks_today) to open.filter { it.dueDate == today }.sortedWith(order))
            add(stringResource(R.string.tasks_tomorrow) to open.filter { it.dueDate == today.plusDays(1) }.sortedWith(order))
            open.mapNotNull { it.dueDate }.filter { it > today.plusDays(1) }.distinct().sorted().forEach { day ->
                add(day.format(dayFormat).replaceFirstChar(Char::uppercaseChar) to open.filter { it.dueDate == day }.sortedWith(order))
            }
            add(stringResource(R.string.tasks_no_date) to open.filter { it.dueDate == null }.sortedByDescending { whenSaid(it) })
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { title() }
            item(key = "side") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    SegmentedButton(selected = !theirs, onClick = { theirs = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.tasks_mine)) }
                    SegmentedButton(selected = theirs, onClick = { theirs = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.tasks_waiting)) }
                }
            }
            if (tasks.isEmpty()) {
                item {
                    Text(stringResource(R.string.tasks_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val rows: LazyListScope.(List<Task>, Boolean) -> Unit = { list, showDue ->
                items(list, key = { it.id }) { task ->
                    TaskRow(
                        task, from(task), topicOf(task)?.name, overdue = task.dueDate != null && task.dueDate < today && !task.done,
                        onOpen = { onOpenNote(task.id) }, onDone = { vm.setTaskDone(task, it) }, onHide = { vm.hideTask(task) }, showDue = showDue,
                    )
                }
            }
            val row: LazyListScope.(List<Task>) -> Unit = { rows(it, false) }
            if (pinned.isNotEmpty()) {
                item(key = "pinned") { Heading(stringResource(R.string.tasks_pinned)) }
                rows(pinned, true)
            }
            if (suggested.isNotEmpty()) {
                item(key = "fresh") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tasks_fresh), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        TextButton(onClick = onTriage) {
                            Text(stringResource(R.string.tasks_all_suggested, suggested.size))
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                        }
                    }
                }
                items(fresh, key = { "fresh" + it.id }) { task ->
                    SuggestionRow(task, from(task), whenSaid(task), onOpen = { onOpenNote(task.id) }, onAccept = { vm.acceptTask(task) }, onReject = { vm.hideTask(task) }, quote = quotes[task.id])
                }
            }
            groups.forEach { (heading, list) ->
                if (list.isEmpty()) return@forEach
                item(key = "h$heading") { Heading(heading) }
                row(list)
            }
            if (done.isNotEmpty()) {
                item(key = "done") {
                    TextButton(onClick = { showDone = !showDone }) { Text(stringResource(R.string.tasks_done, done.size)) }
                }
                if (showDone) row(done)
            }
            // Room for the button over the last row.
            item { Spacer(Modifier.height(72.dp)) }
        }
        FloatingActionButton(
            onClick = onNewNote,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        ) { Icon(Icons.Default.Add, stringResource(R.string.tasks_new)) }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

private fun Task.title(): String = (if (own) heading else Checklist.head(what) ?: what).replaceFirstChar(Char::uppercaseChar)

/** A line of the note under its title: the text, or the first words of the text when the title is taken from it. */
private fun Task.preview(): String? {
    val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
    return (if (what.isBlank()) lines.drop(1) else lines).firstOrNull()
}

@Composable
internal fun SuggestionRow(
    task: Task,
    from: String?,
    saidMs: Long,
    onOpen: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    quote: String? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(task.what.replaceFirstChar(Char::uppercaseChar), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // A short task means little alone; the words around it say whether it is one.
            quote?.let {
                Text(
                    stringResource(R.string.tasks_quote, it), style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            // A meeting's title already carries its date and time.
            val said = saidMs.takeIf { it > 0 && !task.meeting }?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", locale))
            }
            val promises = (task.person ?: from)?.takeIf { task.dir == Task.Dir.Theirs }?.let { stringResource(R.string.tasks_promises, it) }
            val due = task.dueDate?.format(DateTimeFormatter.ofPattern("d MMM", locale))
                ?.let { d -> stringResource(R.string.tasks_due, d + (task.dueTime?.let { ", $it" } ?: "")) }
            val meta = listOfNotNull(promises, due, from.takeIf { promises == null || task.person != it }, said).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onReject) { Icon(Icons.Default.Close, stringResource(R.string.tasks_reject), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        FilledTonalIconButton(onClick = onAccept) { Icon(Icons.Default.Check, stringResource(R.string.tasks_accept)) }
    }
}

/** One task in the list: a tick, the words, and whose, on what and when under them; a tap opens it up close. */
@Composable
private fun TaskRow(
    task: Task, from: String?, topic: String?, overdue: Boolean, onOpen: () -> Unit, onDone: (Boolean) -> Unit, onHide: () -> Unit, showDue: Boolean = false,
) {
    val locale = LocalConfiguration.current.locales[0]
    val swipe = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = swipe,
        backgroundContent = { SwipeBackground(swipe.dismissDirection) },
        onDismiss = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> onDone(!task.done)
                SwipeToDismissBoxValue.EndToStart -> onHide()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            scope.launch { swipe.reset() }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = onOpen).padding(vertical = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(checked = task.done, onCheckedChange = onDone)
            Column(Modifier.weight(1f).padding(top = 12.dp, bottom = 8.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    task.title(),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                    color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                task.preview()?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val due = task.dueDate?.takeIf { overdue || showDue }?.format(DateTimeFormatter.ofPattern("d MMM", locale))
                val who = (task.person?.takeIf { task.dir == Task.Dir.Theirs } ?: from)
                val about = task.about?.let { stringResource(R.string.tasks_about, it) }
                val progress = task.items.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.tasks_items_done, it.count { i -> i.done }, it.size) }
                // The phone's own reading of days in the text is rougher than the Mac's; it says so.
                val guess = if (task.source == Task.Source.Phone) stringResource(R.string.tasks_from_text) else null
                val meta = listOfNotNull(listOfNotNull(due, task.dueTime?.toString()).joinToString(", ").ifEmpty { null }, who, topic, about, progress, guess)
                    .joinToString(" · ")
                if (meta.isNotEmpty() || task.voices.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (task.voices.isNotEmpty()) {
                            Icon(Icons.Rounded.Mic, stringResource(R.string.note_voice_card), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                task.doneHint?.takeIf { !task.done }?.let { hint ->
                    Text(
                        stringResource(R.string.tasks_done_hint, hint.quote),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue) {
    val done = direction == SwipeToDismissBoxValue.StartToEnd
    if (direction == SwipeToDismissBoxValue.Settled) return
    Box(
        Modifier.fillMaxSize().background(if (done) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer).padding(horizontal = 20.dp),
        contentAlignment = if (done) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(
            if (done) Icons.Default.Check else Icons.Default.Close,
            contentDescription = null,
            tint = if (done) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

internal const val LONG_RECORD_MS = 10 * 60_000L

/** A suggestion this old is no news; it waits at the end of the queue. */
internal const val FRESH_MS = 14 * 24 * 60 * 60 * 1000L
private const val FRESH_SHOWN = 3
