package dev.timurt.simplerecord.tasks.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.data.personOf
import dev.timurt.simplerecord.library.labels.Deadline
import dev.timurt.simplerecord.library.labels.Reminders
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.ui.formatDuration
import dev.timurt.simplerecord.ui.shortTitle
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.UUID

private data class ItemDraft(val id: String, val text: TextFieldValue, val done: Boolean)

/**
 * A task as a note: a title, free text, a list with circles, dictation at the cursor with the voice kept beside,
 * the deadline, who and what it is about. A task from a conversation keeps its words and the way back to them on top.
 * Everything is written as it is typed; back leaves nothing unsaved. [fresh] - a new note, nothing to wait for.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NoteScreen(
    vm: LibraryViewModel,
    id: String,
    fresh: Boolean,
    onBack: () -> Unit,
    onOpenCall: (CallEntry, Long?) -> Unit,
    onOpenMacRecord: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val calls by vm.callsByTranscript.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val recorder by vm.dictaphoneState.collectAsStateWithLifecycle()
    val recordingFor by vm.dictaphoneTask.collectAsStateWithLifecycle()
    val task = tasks.firstOrNull { it.id == id }

    var title by remember { mutableStateOf(TextFieldValue("")) }
    var body by remember { mutableStateOf(TextFieldValue("")) }
    val items = remember { mutableStateListOf<ItemDraft>() }
    var loaded by remember { mutableStateOf(fresh) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    val requester = { key: String -> requesters.getOrPut(key) { FocusRequester() } }
    var focusOn by remember { mutableStateOf<String?>(if (fresh) TITLE else null) }
    var focused by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { if (fresh) vm.createNote(id) }
    LaunchedEffect(task != null) {
        if (loaded || task == null) return@LaunchedEffect
        title = TextFieldValue(task.what)
        body = TextFieldValue(task.body, TextRange(task.body.length))
        items.addAll(task.items.map { ItemDraft(it.id, TextFieldValue(it.text), it.done) })
        loaded = true
    }
    LaunchedEffect(focusOn) {
        val key = focusOn ?: return@LaunchedEffect
        // The field asked for may appear only in this frame.
        delay(FOCUS_DELAY_MS)
        runCatching { requesters[key]?.requestFocus() }
        focusOn = null
    }

    val drafts = { items.map { Task.Item(0, it.text.text, it.done, it.id) } }
    val save by rememberUpdatedState { if (loaded) vm.saveNote(id, title.text, body.text, drafts()) }
    val leave by rememberUpdatedState { if (loaded) vm.leaveNote(id, title.text, body.text, drafts()) else Unit }
    val snapshot = listOf(title.text, body.text) + items.map { "${it.id}:${it.done}:${it.text.text}" }
    LaunchedEffect(snapshot) {
        if (!loaded) return@LaunchedEffect
        delay(SAVE_DELAY_MS)
        save()
    }
    // Dictated phrases go where the cursor was last, in the text or an item; the title keeps to typing.
    val place = { phrases: List<Segment> ->
        val words = phrases.joinToString(" ") { it.text.trim() }.trim()
        if (words.isNotEmpty()) {
            val i = items.indexOfFirst { it.id == focused }
            if (i >= 0) items[i] = items[i].copy(text = spliced(items[i].text, words)) else body = spliced(body, words)
        }
    }
    val live by vm.liveText.collectAsStateWithLifecycle()
    LaunchedEffect(live.lines, loaded) { if (loaded) place(vm.takeDictated(id)) }
    DisposableEffect(Unit) {
        vm.openDictation(id)
        onDispose {
            if (loaded) place(vm.takeDictated(id))
            leave()
            vm.closeDictation(id)
            vm.endLoop()
        }
    }

    val call = task?.let { calls[it.key] }
    val unknown = stringResource(R.string.unknown_number)
    val from = task?.let { t -> if (t.own) t.who else call?.let { displayName(it.info?.number, names, unknown) } ?: t.title?.let(::shortTitle) }
    val person = task?.let { t -> if (t.own) t.who else call?.let { personOf(it, names) } }
    val topic = task?.let { t -> (if (t.own) t.topic else recordTopics[t.key]?.topic)?.let { tid -> topics.firstOrNull { it.id == tid } } }
    var menu by remember { mutableStateOf(false) }
    var pickingDue by remember { mutableStateOf(false) }
    var pickingWho by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val ownVoice = recorder !is RecordingState.Idle && recordingFor == id
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startVoice(id) else Toast.makeText(context, R.string.dictaphone_mic_denied, Toast.LENGTH_LONG).show()
    }
    val voice: () -> Unit = {
        when {
            ownVoice -> {
                save()
                vm.stopVoice()
            }
            recorder !is RecordingState.Idle -> Toast.makeText(context, R.string.note_voice_busy, Toast.LENGTH_SHORT).show()
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
                save()
                vm.startVoice(id)
            }
            else -> mic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val toList: () -> Unit = {
        val text = body.text
        val cursor = body.selection.start.coerceIn(0, text.length)
        val start = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (cursor == 0 || it < 0) 0 else it + 1 }
        val end = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(start, end).trim()
        val item = ItemDraft(UUID.randomUUID().toString(), TextFieldValue(line, TextRange(line.length)), false)
        // The line under the cursor becomes an item; anywhere else a new empty item starts.
        if (focused == BODY && line.isNotEmpty()) {
            val from = if (end == text.length && start > 0) start - 1 else start
            val to = if (end < text.length) end + 1 else end
            val rest = text.removeRange(from, to)
            body = TextFieldValue(rest, TextRange(from.coerceAtMost(rest.length)))
            items.add(item)
        } else {
            items.add(item.copy(text = TextFieldValue("")))
        }
        focusOn = items.last().id
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            Spacer(Modifier.weight(1f))
            if (task != null) {
                IconButton(onClick = { vm.setTaskPinned(task, !task.pinned) }) {
                    Icon(
                        if (task.pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        stringResource(if (task.pinned) R.string.note_unpin else R.string.note_pin),
                        tint = if (task.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.note_more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        task.dueDate?.let { date ->
                            DropdownMenuItem(text = { Text(stringResource(R.string.action_remind)) }, onClick = {
                                menu = false
                                runCatching { context.startActivity(Reminders.intent(Deadline(task.heading, date, task.dueTime), from ?: task.heading)) }
                            })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }, onClick = {
                            menu = false
                            if (task.voices.isEmpty()) {
                                vm.hideTask(task)
                                onBack()
                            } else {
                                confirmDelete = true
                            }
                        })
                    }
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Field(
                value = title,
                onValueChange = { v ->
                    // Enter in the title goes on to the text.
                    if ('\n' in v.text) {
                        title = TextFieldValue(v.text.replace("\n", ""), TextRange(v.text.indexOf('\n')))
                        body = body.copy(selection = TextRange(body.text.length))
                        focusOn = BODY
                    } else {
                        title = v
                    }
                },
                hint = stringResource(R.string.note_title_hint),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth().focusRequester(requester(TITLE)).onFocusChanged { if (it.isFocused) focused = TITLE },
            )
            if (task != null) {
                Attributes(
                    task, from, person, topic, locale,
                    onDue = { pickingDue = true },
                    onPerson = { if (task.own) pickingWho = true else person?.let(onOpenPerson) },
                    onTopic = { if (task.own) pickingWho = true else topic?.let { onOpenTopic(it.id) } },
                )
            }
            if (task != null && !task.own) Source(vm, task, call, onOpenCall, onOpenMacRecord)
            Field(
                value = body,
                onValueChange = { body = it },
                hint = stringResource(if (task?.own != false) R.string.note_body_hint else R.string.note_body_more_hint),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth().heightIn(min = if (items.isEmpty()) BODY_MIN_HEIGHT else 24.dp)
                    .focusRequester(requester(BODY)).onFocusChanged { if (it.isFocused) focused = BODY },
            )
            // A removed field may still report a change while it goes, so every change finds its item by id.
            val at = { itemId: String -> items.indexOfFirst { it.id == itemId } }
            items.forEach { item ->
                key(item.id) {
                    ItemLine(
                        item,
                        focused = focused == item.id,
                        modifier = Modifier.focusRequester(requester(item.id)).onFocusChanged { if (it.isFocused) focused = item.id },
                        onToggle = { at(item.id).takeIf { it >= 0 }?.let { i -> items[i] = items[i].copy(done = !items[i].done) } },
                        onRemove = {
                            val i = at(item.id)
                            if (i >= 0) {
                                items.removeAt(i)
                                focusOn = items.getOrNull(i - 1)?.id ?: BODY
                            }
                        },
                        onValueChange = { v ->
                            val i = at(item.id)
                            val nl = v.text.indexOf('\n')
                            when {
                                i < 0 -> Unit
                                nl < 0 -> items[i] = items[i].copy(text = v)
                                // Enter on an empty item ends the list; the text goes on from a new line.
                                v.text.isBlank() -> {
                                    items.removeAt(i)
                                    val text = if (body.text.isEmpty() || body.text.endsWith('\n')) body.text else body.text + "\n"
                                    body = TextFieldValue(text, TextRange(text.length))
                                    focusOn = BODY
                                }
                                else -> {
                                    val head = v.text.substring(0, nl)
                                    val tail = v.text.substring(nl + 1).replace("\n", " ")
                                    items[i] = items[i].copy(text = TextFieldValue(head, TextRange(head.length)))
                                    val next = ItemDraft(UUID.randomUUID().toString(), TextFieldValue(tail, TextRange(0)), false)
                                    items.add(i + 1, next)
                                    focusOn = next.id
                                }
                            }
                        },
                    )
                }
            }
            task?.voices?.mapNotNull(calls::get)?.forEach { VoiceCard(vm, it) }
            task?.doneHint?.takeIf { !task.done }?.let { hint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val hintCall = vm.macRecordOf(hint.record)?.file?.let(calls::get)
                        if (hintCall != null) onOpenCall(hintCall, hint.atMs) else onOpenMacRecord(hint.record)
                    }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tasks_done_hint, hint.quote), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        if (ownVoice) Recording(vm) else HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (task?.state == Task.State.Suggested) {
                TextButton(onClick = { vm.hideTask(task); onBack() }) { Text(stringResource(R.string.triage_reject)) }
                Spacer(Modifier.weight(1f))
                Button(onClick = { vm.acceptTask(task) }) { Text(stringResource(R.string.tasks_accept)) }
            } else {
                TextButton(onClick = toList) {
                    Icon(Icons.Rounded.Checklist, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.note_list))
                }
                TextButton(onClick = voice, enabled = loaded) {
                    Icon(if (ownVoice) Icons.Rounded.Stop else Icons.Rounded.Mic, null, Modifier.size(20.dp), tint = if (ownVoice) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (ownVoice) R.string.note_voice_stop else R.string.note_voice))
                }
                Spacer(Modifier.weight(1f))
                if (task != null) {
                    FilledTonalButton(onClick = {
                        vm.setTaskDone(task, !task.done)
                        if (!task.done) onBack()
                    }) { Text(stringResource(if (task.done) R.string.task_undone else R.string.tasks_done_hint_yes)) }
                }
            }
        }
    }
    if (confirmDelete && task != null) {
        // The voice goes with the note, into the trash here and on the Mac.
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.note_delete_title)) },
            text = { Text(stringResource(R.string.note_delete_voice)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.hideTask(task, dropVoices = true)
                    onBack()
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (pickingDue && task != null) DueSheet(vm, task, onDismiss = { pickingDue = false })
    if (pickingWho && task != null) WhoSheet(vm, task, topics, onDismiss = { pickingWho = false })
}

/** A text field that looks like the page: no frame, a grey hint while empty. */
@Composable
private fun Field(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, hint: String, style: TextStyle, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurface
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = style.copy(color = color),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = modifier,
        decorationBox = { inner ->
            Box {
                if (value.text.isEmpty()) Text(hint, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                inner()
            }
        },
    )
}

@Composable
private fun ItemLine(
    item: ItemDraft,
    focused: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onValueChange: (TextFieldValue) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onToggle, modifier = Modifier.size(36.dp)) {
            Icon(
                if (item.done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                null,
                tint = if (item.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        val style = MaterialTheme.typography.bodyLarge.copy(
            textDecoration = if (item.done) TextDecoration.LineThrough else null,
            color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        BasicTextField(
            value = item.text,
            onValueChange = onValueChange,
            textStyle = style,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = modifier.weight(1f),
        )
        if (focused) {
            IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Deadline, person and topic as chips; an empty one of the user's own task invites to set it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Attributes(
    task: Task,
    from: String?,
    person: String?,
    topic: Topic?,
    locale: java.util.Locale,
    onDue: () -> Unit,
    onPerson: () -> Unit,
    onTopic: () -> Unit,
) {
    val today = LocalDate.now()
    val overdue = task.dueDate != null && task.dueDate < today && !task.done
    val due = task.dueDate?.let { d ->
        when (d) {
            today -> stringResource(R.string.tasks_today)
            today.plusDays(1) -> stringResource(R.string.tasks_tomorrow)
            else -> d.format(DateTimeFormatter.ofPattern("d MMM", locale))
        } + (task.dueTime?.let { ", $it" } ?: "")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(
            onClick = onDue,
            label = { Text(due ?: stringResource(R.string.note_due)) },
            leadingIcon = { Icon(Icons.Rounded.Event, null, Modifier.size(18.dp)) },
            colors = if (overdue) AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.error) else AssistChipDefaults.assistChipColors(),
        )
        if (task.own || person != null) {
            AssistChip(
                onClick = onPerson,
                label = { Text((if (task.own) person else from) ?: stringResource(R.string.note_person), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)) },
            )
        }
        if (task.own || topic != null) {
            AssistChip(
                onClick = onTopic,
                label = { Text(topic?.name ?: stringResource(R.string.note_topic), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Label, null, Modifier.size(18.dp)) },
            )
        }
    }
}

/** Where a task from a conversation was said: the words, played in a loop for a call, and the way to them. */
@Composable
private fun Source(vm: LibraryViewModel, task: Task, call: CallEntry?, onOpenCall: (CallEntry, Long?) -> Unit, onOpenMacRecord: (String) -> Unit) {
    val quote by produceState<String?>(null, task.id) { value = vm.quotes(listOf(task))[task.id] }
    var listening by remember { mutableStateOf(false) }
    // The Mac says where its words start; the model's own moment is a rougher mark, so more plays before it.
    val range = task.quoteAtMs?.let { (it - QUOTE_LEAD_MS).coerceAtLeast(0)..it + QUOTE_LENGTH_MS }
        ?: task.atMs?.let { (it - LISTEN_BEFORE_MS).coerceAtLeast(0)..it + LISTEN_AFTER_MS }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.note_from_call), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            quote?.let {
                Text(stringResource(R.string.tasks_quote, it), style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (call != null && range != null) {
                    OutlinedButton(onClick = {
                        if (listening) vm.endLoop() else vm.loop(call, range)
                        listening = !listening
                    }) {
                        Icon(if (listening) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (listening) R.string.task_stop else R.string.task_listen))
                    }
                }
                if (call != null || task.meeting) {
                    TextButton(onClick = {
                        vm.endLoop()
                        if (task.meeting) onOpenMacRecord(task.key.removePrefix(Task.MEETING)) else call?.let { onOpenCall(it, task.atMs) }
                    }) { Text(stringResource(if (task.meeting) R.string.task_open_record else R.string.task_open_call)) }
                }
            }
        }
    }
}

/** The voice note being recorded into this note: time, what the recognition is doing, pause. Stop is below. */
@Composable
private fun Recording(vm: LibraryViewModel) {
    val ms by vm.dictaphoneMs.collectAsStateWithLifecycle()
    val paused by vm.dictaphonePaused.collectAsStateWithLifecycle()
    val live by vm.liveText.collectAsStateWithLifecycle()
    val status = when {
        paused -> R.string.dictaphone_paused
        live.lost -> R.string.note_voice_lost
        !live.running -> R.string.note_voice_no_model
        !live.ready -> R.string.dictaphone_live_loading
        live.speaking -> R.string.note_voice_hearing
        else -> R.string.note_voice_listening
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(if (paused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(formatDuration(ms), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(status),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = vm::toggleVoicePause) {
            Icon(if (paused) Icons.Rounded.Mic else Icons.Rounded.Pause, stringResource(if (paused) R.string.dictaphone_resume else R.string.dictaphone_pause))
        }
    }
}

/** [words] put in at the cursor of [value], spaced from the text around them; the cursor goes after them. */
private fun spliced(value: TextFieldValue, words: String): TextFieldValue {
    val text = value.text
    val from = value.selection.min.coerceIn(0, text.length)
    val to = value.selection.max.coerceIn(from, text.length)
    val before = if (from > 0 && !text[from - 1].isWhitespace()) " " else ""
    val after = if (to < text.length && !text[to].isWhitespace()) " " else ""
    return TextFieldValue(text.substring(0, from) + before + words + after + text.substring(to), TextRange(from + before.length + words.length))
}

/** A voice note of the task, played here. */
@Composable
private fun VoiceCard(vm: LibraryViewModel, call: CallEntry) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val mine = state.key == call.key
    val playing = mine && state.playing
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large).clickable { vm.toggle(call) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { vm.toggle(call) }) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (playing) R.string.dictaphone_pause else R.string.action_play))
        }
        Text(stringResource(R.string.note_voice_card), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        val total = call.durationMs ?: 0L
        Text(
            if (mine) "${formatDuration(state.positionMs)} / ${formatDuration(total)}" else formatDuration(total),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DueSheet(vm: LibraryViewModel, task: Task, onDismiss: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val tomorrow = today.plusDays(1)
    val monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    // The Mac's task has a day only; an hour is for the user's own.
    val pick = { d: LocalDate? -> vm.setTaskDue(task, d, task.dueTime.takeIf { task.own }) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.task_due_label), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = task.dueDate == today, onClick = { pick(today) }, label = { Text(stringResource(R.string.tasks_today)) })
                FilterChip(selected = task.dueDate == tomorrow, onClick = { pick(tomorrow) }, label = { Text(stringResource(R.string.tasks_tomorrow)) })
                FilterChip(selected = task.dueDate == monday, onClick = { pick(monday) }, label = { Text(stringResource(R.string.task_due_monday)) })
                val other = task.dueDate?.takeIf { it != today && it != tomorrow && it != monday }
                FilterChip(
                    selected = other != null, onClick = { pickingDate = true },
                    label = { Text(other?.format(DateTimeFormatter.ofPattern("d MMM", locale)) ?: stringResource(R.string.task_due_pick)) },
                )
                FilterChip(selected = task.dueDate == null, onClick = { vm.setTaskDue(task, null) }, label = { Text(stringResource(R.string.tasks_no_date)) })
            }
            if (task.own && task.dueDate != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = task.dueTime != null, onClick = { pickingTime = true },
                        label = { Text(task.dueTime?.toString() ?: stringResource(R.string.note_time)) },
                    )
                    if (task.dueTime != null) {
                        FilterChip(selected = false, onClick = { vm.setTaskDue(task, task.dueDate, null) }, label = { Text(stringResource(R.string.note_no_time)) })
                    }
                }
            }
        }
    }
    if (pickingDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (task.dueDate ?: today).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickingDate = false
                    state.selectedDateMillis?.let { pick(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()) }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(state = state) }
    }
    if (pickingTime) {
        val at = task.dueTime ?: LocalTime.of(DEFAULT_HOUR, 0)
        val state = rememberTimePickerState(at.hour, at.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            confirmButton = {
                TextButton(onClick = {
                    pickingTime = false
                    vm.setTaskDue(task, task.dueDate, LocalTime.of(state.hour, state.minute))
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text(stringResource(R.string.action_cancel)) } },
            text = { TimePicker(state = state) },
        )
    }
}

/** Who and what the user's own task is about: a topic of theirs and a person from their calls. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WhoSheet(vm: LibraryViewModel, task: Task, topics: List<Topic>, onDismiss: () -> Unit) {
    val everyCall by vm.everyCall.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    // People the user talks to, the latest first; a contact's numbers go together under the name.
    val people = remember(everyCall, names) {
        everyCall.sortedByDescending { it.startMs }.mapNotNull { c -> c.info?.number?.takeIf { it.isNotBlank() }?.let { n -> (names[n] ?: n) to n } }
            .groupBy({ it.first }, { it.second }).map { (name, numbers) -> name to numbers.distinct() }
    }
    val shown = people.filter { query.isBlank() || it.first.contains(query.trim(), ignoreCase = true) || it.second.any { n -> n.contains(query.trim()) } }.take(PEOPLE_SHOWN)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.note_topic), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = task.topic == null, onClick = { vm.setTaskTopic(task, null) }, label = { Text(stringResource(R.string.note_no_topic)) })
                topics.filter { !it.archived && !it.deleted }.forEach { t ->
                    FilterChip(selected = task.topic == t.id, onClick = { vm.setTaskTopic(task, t.id) }, label = { Text(t.name) })
                }
            }
            Text(stringResource(R.string.note_person), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(stringResource(R.string.note_people_search)) }, modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = task.who == null, onClick = { vm.setTaskPerson(task, null, emptyList()) }, label = { Text(stringResource(R.string.note_no_person)) })
                shown.forEach { (name, numbers) ->
                    FilterChip(selected = task.who == name, onClick = { vm.setTaskPerson(task, name, numbers) }, label = { Text(name) })
                }
                // A name not among the calls is taken as typed.
                val typed = query.trim()
                if (typed.isNotEmpty() && people.none { it.first.equals(typed, ignoreCase = true) }) {
                    FilterChip(selected = false, onClick = { vm.setTaskPerson(task, typed, emptyList()) }, label = { Text(stringResource(R.string.note_person_new, typed)) })
                }
            }
        }
    }
}

private const val TITLE = "title"
private const val BODY = "body"
private const val SAVE_DELAY_MS = 600L
private const val FOCUS_DELAY_MS = 50L
private val BODY_MIN_HEIGHT = 120.dp
private const val PEOPLE_SHOWN = 24
private const val DEFAULT_HOUR = 10

// The words of a promise start a little before the moment the model named and run on after it.
private const val LISTEN_BEFORE_MS = 3_000L
private const val LISTEN_AFTER_MS = 6_000L
private const val QUOTE_LEAD_MS = 500L
private const val QUOTE_LENGTH_MS = 9_000L
