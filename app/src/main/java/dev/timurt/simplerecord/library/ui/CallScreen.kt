package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import android.app.Activity
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import dev.timurt.simplerecord.library.data.personOf
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.macsync.MacCard
import dev.timurt.simplerecord.core.model.Mark
import android.content.ClipData
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import dev.timurt.simplerecord.core.text.SearchText
import dev.timurt.simplerecord.core.text.TranscriptSearch
import dev.timurt.simplerecord.library.player.Waveform
import dev.timurt.simplerecord.recording.memo.RECORD_RED
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.clickable
import androidx.compose.material3.FilterChip
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.transcription.data.JobState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.rememberCoroutineScope
import dev.timurt.simplerecord.library.data.DeleteResult
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.data.JobError
import dev.timurt.simplerecord.transcription.data.TranscriptJob
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Side
import dev.timurt.simplerecord.transcription.engine.Word
import dev.timurt.simplerecord.core.text.formatPhone
import dev.timurt.simplerecord.transcription.voice.VoiceCheck
import dev.timurt.simplerecord.ui.formatDuration

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CallScreen(
    vm: LibraryViewModel,
    callKey: String,
    onBack: () -> Unit,
    onOpenPerson: (String) -> Unit = {},
    onOpenTopic: (String) -> Unit = {},
    onOpenNote: (String) -> Unit = {},
) {
    val call = remember(callKey) { vm.call(callKey) }
    if (call == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val context = LocalContext.current
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val labels by vm.labels.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val installed by vm.modelInstalled.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val job = jobs[call.transcriptKey]
    var segments by remember { mutableStateOf<List<Segment>?>(null) }
    LaunchedEffect(job?.state, job?.progress) { segments = vm.transcript(call) }
    var wave by remember { mutableStateOf<Waveform?>(null) }
    LaunchedEffect(call.key) { wave = vm.wave(call) }
    var marks by remember { mutableStateOf<List<Mark>>(emptyList()) }
    var marksVersion by remember { mutableIntStateOf(0) }
    // Deleted ones too: a note deleted here must not come back from the Mac's card before the next pass.
    var deletedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(marksVersion) {
        val all = vm.marks(call, withDeleted = true)
        marks = all.filter { !it.deleted }.sortedBy { it.atMs }
        deletedIds = all.filter { it.deleted }.map { it.id }.toSet()
    }
    var card by remember { mutableStateOf<MacCard?>(null) }
    var editing by remember { mutableStateOf<NoteRow?>(null) }
    var checking by remember { mutableStateOf<Pair<Segment, Word>?>(null) }
    val notes = remember(marks, card, deletedIds) { noteRows(marks, card, deletedIds) }
    val playback by vm.playback.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val names by vm.names.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val macTextModel by vm.macTextModel.collectAsStateWithLifecycle()
    val memo = call.info?.direction == CallDirection.Memo
    val name = labels[call.transcriptKey]?.title
        ?: if (memo) stringResource(R.string.direction_memo) else callTitle(call, names, stringResource(R.string.unknown_number))
    val isCurrent = player.key == call.key
    val position = if (isCurrent) player.positionMs else -1
    val list = segments.orEmpty()
    val current = if (position < 0) -1 else list.indexOfLast { it.startMs <= position + HIGHLIGHT_LEAD_MS }
    val macLinked by vm.macLinked.collectAsStateWithLifecycle()
    LaunchedEffect(call.key, macLinked) {
        if (macLinked) {
            card = vm.macCard(call)
            marksVersion++
        }
    }
    var fromMac by remember { mutableStateOf(false) }
    var mac by remember { mutableStateOf<MacSync.MacTranscript?>(null) }
    LaunchedEffect(fromMac) { if (fromMac && mac !is MacSync.MacTranscript.Ready) mac = vm.macTranscript(call) }
    val label = labels[call.transcriptKey]
    val speakers = sideNames(call, names, label?.parties)
    val summary = card?.summary?.takeIf { it.isNotBlank() }
    var voice by remember { mutableStateOf<VoiceCheck.Verdict?>(null) }
    LaunchedEffect(call.key, job?.state) { voice = vm.voiceVerdict(call) }
    // A matching voice is the normal case and needs no card.
    val voiceNote = voice?.takeIf { it !is VoiceCheck.Verdict.Same }
    val statusVisible = segments != null && !(job?.state == JobState.Done && list.isNotEmpty())
    val spam = label?.isSpam == true
    // The Mac's text is offered only once the Mac is known to hold this record.
    val macRecords by vm.macRecords.collectAsStateWithLifecycle()
    val onMac = remember(call.key, macRecords) { vm.macRecordId(call) != null }
    // Items above the first phrase; only blocks with something to show are added.
    val headerItems = 1 + (if (!fromMac) listOf(spam, voiceNote != null, statusVisible, summary != null, notes.isNotEmpty()).count { it } else 0)
    val listState = rememberLazyListState()
    LaunchedEffect(current) {
        if (current >= 0 && player.playing && !searching && !listState.isScrollInProgress) listState.animateScrollToItem(headerItems + current)
    }
    // Opened at a place, from a task or an answer: the text starts there, a phrase before it for context, not at the top.
    var placed by remember(call.key) { mutableStateOf(false) }
    LaunchedEffect(current, list.size) {
        if (!placed && current > 0 && !player.playing) {
            listState.scrollToItem(headerItems + current - 1)
            placed = true
        }
    }
    val needle = remember(query) { SearchText.terms(query) }
    val hits = remember(list, needle) { if (needle.isEmpty()) emptyList() else list.indices.filter { SearchText.hits(list[it].text, needle) } }
    var hit by remember(hits) { mutableIntStateOf(0) }
    LaunchedEffect(hits, hit) { hits.getOrNull(hit)?.let { listState.animateScrollToItem(headerItems + it) } }
    val durationMs = (if (isCurrent && player.durationMs > 0) player.durationMs else call.durationMs ?: 0).coerceAtLeast(1)
    val seek = { at: Long -> vm.cue(call, at) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onDeleteConsent(it.resultCode == Activity.RESULT_OK)
        onBack()
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (searching) {
            SearchBar(
                query = query,
                onQuery = { query = it },
                found = hits.size,
                current = hit,
                onPrev = { if (hits.isNotEmpty()) hit = (hit - 1 + hits.size) % hits.size },
                onNext = { if (hits.isNotEmpty()) hit = (hit + 1) % hits.size },
                onClose = {
                    searching = false
                    query = ""
                },
            )
        } else Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            // The name leads to the person: all calls with them, their topics and promises.
            val person = personOf(call, names)
            Column(Modifier.weight(1f).clickable(enabled = person != null) { person?.let(onOpenPerson) }) {
                Text(name, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!memo) DirectionIcon(call.info?.direction ?: CallDirection.Unknown)
                    Text(
                        callSubtitle(call),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val starred = label?.starred == true
            if (list.isNotEmpty() && !fromMac) {
                // The open player would sit between the keyboard and the found phrase.
                IconButton(onClick = {
                    searching = true
                    expanded = false
                }) { Icon(Icons.Rounded.Search, stringResource(R.string.action_search_in_call)) }
            }
            IconButton(onClick = { vm.setStarred(call, !starred) }) {
                Icon(
                    if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    stringResource(if (starred) R.string.action_unstar else R.string.action_star),
                    tint = if (starred) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.action_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_share_recording)) },
                        leadingIcon = { Icon(Icons.Rounded.Share, null) },
                        onClick = {
                            menu = false
                            context.startActivity(vm.shareIntent(call))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_share_m4a)) },
                        leadingIcon = { Icon(Icons.Rounded.AudioFile, null) },
                        onClick = {
                            menu = false
                            exporting = true
                            scope.launch {
                                runCatching { vm.shareAsM4aIntent(call) }
                                    .onSuccess { context.startActivity(it) }
                                    .onFailure { Toast.makeText(context, R.string.share_m4a_failed, Toast.LENGTH_SHORT).show() }
                                exporting = false
                            }
                        },
                    )
                    if (list.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_share_text)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Notes, null) },
                            onClick = {
                                menu = false
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, name)
                                    .putExtra(Intent.EXTRA_TEXT, plainText(list, speakers))
                                context.startActivity(Intent.createChooser(send, null))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_copy)) },
                            leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                            onClick = {
                                menu = false
                                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, plainText(list, speakers)))
                                Toast.makeText(context, R.string.transcript_copied, Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                    if (macLinked) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_send_to_mac)) },
                            leadingIcon = { Icon(Icons.Rounded.Laptop, null) },
                            onClick = {
                                menu = false
                                scope.launch {
                                    Toast.makeText(context, sendOutcomeText(context, vm.sendToMac(listOf(call))), Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_rename)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = {
                            menu = false
                            renaming = true
                        },
                    )
                    if (installed && job?.state == JobState.Done) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_transcribe_again)) },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                            onClick = {
                                menu = false
                                vm.transcribe(call)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(if (spam) R.string.action_not_spam else R.string.action_mark_spam)) },
                        leadingIcon = { Icon(if (spam) Icons.Rounded.VerifiedUser else Icons.Rounded.Block, null) },
                        onClick = {
                            menu = false
                            vm.setSpam(call, !spam)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menu = false
                            confirmDelete = true
                        },
                    )
                }
            }
        }
        LazyColumn(
            state = listState,
            // Room for the docked player, so the last phrase can scroll above it.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (expanded) 300.dp else 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val topicKey = call.transcriptKey
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.weight(1f)) {
                        TopicLine(
                            topics, recordTopics[topicKey],
                            onSet = { vm.setRecordTopic(topicKey, it) }, onCreate = { vm.createTopic(it, topicKey) }, onDismiss = { vm.dismissTopicSuggestion(topicKey) },
                            byNumber = Topic.byNumber(topics, call.info?.number),
                            onOpen = onOpenTopic,
                        )
                    }
                    if (onMac) {
                        FilterChip(
                            selected = fromMac,
                            onClick = { fromMac = !fromMac },
                            label = { Text(stringResource(R.string.transcript_source_mac)) },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            // The user's open notes about this person, made on their page or on the Mac.
            val person = personOf(call, names)
            val number = call.info?.number
            val forgetNot = if (person == null) emptyList() else tasks.filter { t ->
                t.own && !t.done && !t.deleted && (t.who == person || number != null && number in t.numbers)
            }
            if (forgetNot.isNotEmpty()) item { OpenTasks(stringResource(R.string.call_forget_not), forgetNot, onOpen = { onOpenNote(it.id) }, onDone = { vm.setTaskDone(it, true) }) }
            if (fromMac) {
                // Simple Talk keeps calls under a second queued forever; nothing to wait for.
                val tooShort = (call.durationMs ?: Long.MAX_VALUE) < 1000
                val ready = mac as? MacSync.MacTranscript.Ready
                val macId = if (ready != null) vm.macRecordId(call) else null
                if (ready != null && macId != null && macTextModel != false) {
                    item { MacWorkRow(hasSummary = ready.transcript.summary.isNotBlank()) { work, done -> vm.askMac(macId, work, done) } }
                }
                macItems(if (tooShort && mac == MacSync.MacTranscript.Pending) MacSync.MacTranscript.Empty else mac, position) { vm.playFrom(call, it) }
            } else {
                if (spam) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (label!!.reasons.isEmpty()) stringResource(R.string.label_spam)
                                else stringResource(R.string.label_spam_because, label.reasons.joinToString(", ")),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { vm.setSpam(call, false) }) { Text(stringResource(R.string.action_not_spam)) }
                        }
                    }
                }
                voiceNote?.let { v -> item { VoiceCard(v, call.info?.number?.let(names::get) ?: name, names) } }
                if (statusVisible) item { StatusCard(job, segments, installed, durationMs, onTranscribe = { vm.transcribe(call) }, onResume = { vm.transcribeRest(call) }) }
                if (summary != null) {
                    item {
                        val transcript = remember(list) { list.map { TranscriptSearch.Piece(it.startMs, it.endMs, it.side?.name.orEmpty(), it.text) } }
                        SummaryCard(summary, transcript) { vm.playFrom(call, it) }
                    }
                }
                if (notes.isNotEmpty()) item { NotesBlock(notes, onSeek = { vm.playFrom(call, it) }, onEdit = { editing = it }) }
                itemsIndexed(list) { i, segment ->
                    // A dialog names the speaker where the turn changes, not on every line.
                    val speaker = segment.side?.takeIf { it != list.getOrNull(i - 1)?.side }?.let(speakers::getValue)
                    SegmentRow(segment, speaker, highlighted = i == current, positionMs = position, needle = needle) { word ->
                        if (word.alt != null) {
                            // While the user picks a reading, the word plays again and again with a little around it.
                            vm.loop(call, loopAround(segment, word))
                            checking = segment to word
                        } else {
                            vm.playFrom(call, (word.startMs - SEEK_LEAD_MS).coerceAtLeast(0))
                        }
                    }
                }
            }
        }
    }
    // While typing a search the keyboard and the player together would leave no room for the text.
    if (!(searching && WindowInsets.isImeVisible)) CallPlayer(
        wave = wave,
        marks = marks.map { it.atMs },
        playing = isCurrent && player.playing,
        positionMs = position.coerceAtLeast(0),
        durationMs = durationMs,
        expanded = expanded,
        playback = playback,
        onExpand = { expanded = it },
        onToggle = { vm.toggle(call) },
        onSeek = seek,
        onSkip = { delta -> if (isCurrent) vm.player.skipBy(delta) else vm.cue(call, delta.coerceAtLeast(0)) },
        onMark = {
            vm.addMark(call, position.coerceAtLeast(0))
            marksVersion++
        },
        onPlayback = vm::setPlayback,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
    )
    }

    if (exporting) {
        AlertDialog(
            onDismissRequest = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.share_m4a_preparing), modifier = Modifier.padding(start = 16.dp))
                }
            },
            confirmButton = {},
        )
    }

    if (renaming) {
        var title by remember { mutableStateOf(label?.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.action_rename)) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    placeholder = { Text(if (memo) stringResource(R.string.dictaphone_title_hint) else callTitle(call, names, stringResource(R.string.unknown_number))) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setTitle(call, title.trim().ifEmpty { null })
                    renaming = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    checking?.let { (segment, word) ->
        DisposableEffect(word) { onDispose { vm.endLoop() } }
        WordCheckDialog(
            word = word,
            atMs = word.startMs,
            onDismiss = { checking = null },
            onSave = { text, remember ->
                checking = null
                scope.launch {
                    vm.correctWord(call, segment, word, text, remember)
                    segments = vm.transcript(call)
                }
            },
        )
    }
    editing?.let { row ->
        var text by remember(row.id) { mutableStateOf(row.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.call_note_at, formatDuration(row.atMs ?: 0))) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 2) },
            confirmButton = {
                TextButton(onClick = {
                    if (row.own) vm.updateMark(row.id, text) else vm.editMacNote(call, row.id, row.atMs, text, delete = false)
                    editing = null
                    marksVersion++
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (row.own) vm.deleteMark(row.id) else vm.editMacNote(call, row.id, row.atMs, row.text, delete = true)
                    editing = null
                    marksVersion++
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
        )
    }

    if (confirmDelete) {
        val macLinked by vm.macLinked.collectAsStateWithLifecycle()
        DeleteDialog(
            stringResource(R.string.delete_call_text), macLinked,
            onDelete = { everywhere ->
                scope.launch {
                    when (val result = vm.delete(call, everywhere)) {
                        is DeleteResult.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(result.request).build())
                        DeleteResult.Deleted -> onBack()
                        DeleteResult.Failed -> Toast.makeText(context, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}


@Composable
private fun StatusCard(job: TranscriptJob?, segments: List<Segment>?, installed: Boolean, durationMs: Long, onTranscribe: () -> Unit, onResume: () -> Unit) {
    val state = job?.state
    if (segments == null || (state == JobState.Done && segments.isNotEmpty())) return
    // A stopped or failed run keeps what it recognised; say how far it got rather than hiding it.
    if (segments.isNotEmpty() && state != JobState.Running) {
        Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.transcript_partial, formatDuration(doneMs(job, segments, durationMs)), formatDuration(durationMs)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (installed) TextButton(onClick = onResume) { Text(stringResource(R.string.action_transcribe_rest)) }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            JobState.Running -> {
                Text(stringResource(R.string.transcript_running, (job.progress * 100).toInt()))
                LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
            }
            JobState.Queued -> {
                Text(stringResource(R.string.transcript_queued))
                TextButton(onClick = onTranscribe) { Text(stringResource(R.string.action_transcribe_now)) }
            }
            JobState.Failed -> {
                Text(stringResource(errorText(job.error)), color = MaterialTheme.colorScheme.error)
                if (installed) Button(onClick = onTranscribe) { Text(stringResource(R.string.action_retry)) }
            }
            JobState.Done -> Text(stringResource(R.string.transcript_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            null -> if (installed) {
                Button(onClick = onTranscribe) { Text(stringResource(R.string.action_transcribe)) }
            } else {
                Text(stringResource(R.string.transcript_no_model), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The sides of a split call are read one after the other, so the last line says little; the job's progress counts both. */
private fun doneMs(job: TranscriptJob?, segments: List<Segment>, durationMs: Long): Long =
    if (segments.any { it.side != null }) ((job?.progress ?: 0f) * durationMs).toLong() else segments.last().endMs.coerceAtMost(durationMs)

@Composable
private fun SegmentRow(segment: Segment, speaker: String?, highlighted: Boolean, positionMs: Long, needle: List<SearchText.Term>, onWord: (Word) -> Unit) {
    val base = if (highlighted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val currentWord = if (highlighted) segment.words.indexOfLast { it.startMs <= positionMs + HIGHLIGHT_LEAD_MS } else -1
    val text = buildAnnotatedString {
        segment.words.forEachIndexed { i, word ->
            if (i > 0) append(' ')
            val found = needle.isNotEmpty() && SearchText.matches(word.text, needle)
            var style = when {
                i == currentWord -> SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)
                found -> SpanStyle(color = MaterialTheme.colorScheme.onTertiaryContainer, background = MaterialTheme.colorScheme.tertiaryContainer)
                else -> SpanStyle(color = base)
            }
            // The two models heard different things here: worth a listen.
            if (word.alt != null) style = style.copy(textDecoration = TextDecoration.Underline)
            withLink(LinkAnnotation.Clickable("w$i", TextLinkStyles(style)) { onWord(word) }) { append(word.text) }
        }
    }
    Row(if (speaker != null) Modifier.padding(top = 8.dp) else Modifier) {
        Text(
            formatDuration(segment.startMs),
            style = MaterialTheme.typography.labelMedium,
            color = if (highlighted) accent else MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(52.dp).padding(top = if (speaker != null) 21.dp else 3.dp),
        )
        Column {
            if (speaker != null) {
                Text(
                    speaker,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (segment.side == Side.Me) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                )
            }
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Names for the two sides: the contact for one call, a plain word when the number is unknown or several calls joined. */
@Composable
private fun sideNames(call: CallEntry, names: Map<String, String>, parties: Int?): Map<Side, String> = mapOf(
    Side.Me to stringResource(R.string.side_me),
    Side.Them to if ((parties ?: 1) > 1) {
        stringResource(R.string.side_them_many)
    } else {
        call.info?.number?.let { names[it] } ?: stringResource(R.string.side_them)
    },
)

/**
 * What was said at an underlined word: the reading shown, the other model's, or the user's own. An empty reading
 * of the other model means it heard nothing there, so the word can go.
 */
@Composable
private fun WordCheckDialog(word: Word, atMs: Long, onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit) {
    val trail = word.text.takeLastWhile { !it.isLetterOrDigit() }
    val shown = word.text.trim { !it.isLetterOrDigit() }
    var text by remember { mutableStateOf(shown) }
    var remember by remember { mutableStateOf(false) }
    val choose = { value: String ->
        text = value
        remember = value.firstOrNull()?.isUpperCase() == true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.word_check_title, formatDuration(atMs))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.word_check_hint), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = text == shown, onClick = { choose(shown) }, label = { Text(shown) })
                    word.alt?.let { alt ->
                        if (alt.isEmpty()) {
                            FilterChip(selected = text.isEmpty(), onClick = { choose("") }, label = { Text(stringResource(R.string.word_check_remove)) })
                        } else {
                            FilterChip(selected = text == alt, onClick = { choose(alt) }, label = { Text(alt) })
                        }
                    }
                }
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = text.isNotBlank()) { remember = !remember },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = remember && text.isNotBlank(), onCheckedChange = { remember = it }, enabled = text.isNotBlank())
                    Text(stringResource(R.string.word_check_remember), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(if (text.isBlank()) "" else text.trim() + trail, remember && text.isNotBlank()) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A note or flag to show: the phone's own ([own], editable) or the Mac's, with what the Mac added. */
private data class NoteRow(val id: String, val atMs: Long?, val text: String, val enhanced: String?, val own: Boolean)

private fun noteRows(marks: List<Mark>, card: MacCard?, deletedHere: Set<String>): List<NoteRow> {
    val fromMac = card?.notes.orEmpty().associateBy { it.id }
    val own = marks.map { NoteRow(it.id, it.atMs, it.note.orEmpty(), fromMac[it.id]?.enhanced, own = true) }
    val ownIds = marks.map { it.id }.toSet()
    val gone = card?.deleted.orEmpty() + deletedHere
    val macOnly = card?.notes.orEmpty().filter { it.id !in ownIds && it.id !in gone }.map { NoteRow(it.id, it.atMs, it.text, it.enhanced, own = false) }
    return (own + macOnly).sortedBy { it.atMs ?: Long.MAX_VALUE }
}

/** Says when the other side's voice is not the one its number had, or is like someone else's. */
@Composable
private fun VoiceCard(verdict: VoiceCheck.Verdict, who: String, names: Map<String, String>) {
    val notSame = verdict is VoiceCheck.Verdict.NotSame
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (notSame) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (verdict) {
                is VoiceCheck.Verdict.NotSame -> {
                    Text(stringResource(R.string.voice_not_same_title, who), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(stringResource(R.string.voice_not_same_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                }
                is VoiceCheck.Verdict.LooksLike -> {
                    val like = names[verdict.number] ?: formatPhone(verdict.number)
                    Text(stringResource(R.string.voice_like_title, like), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.voice_like_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is VoiceCheck.Verdict.Same -> Unit
            }
        }
    }
}

/** Notes as lines (the text is the point), bare flags as chips; a long press edits or deletes any of them. */
@Composable
private fun NotesBlock(rows: List<NoteRow>, onSeek: (Long) -> Unit, onEdit: (NoteRow) -> Unit) {
    val (noted, bare) = rows.partition { it.text.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        noted.forEach { r ->
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(onClick = { r.atMs?.let(onSeek) }, onLongClick = { onEdit(r) })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Rounded.EditNote, null, tint = RECORD_RED, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                Text(
                    r.atMs?.let(::formatDuration).orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp).width(44.dp),
                )
                Column {
                    Text(r.text, style = MaterialTheme.typography.bodyMedium)
                    r.enhanced?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (bare.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bare.forEach { r ->
                    // A chip of our own: the stock one has no long press, and a long press captions the flag.
                    Row(
                        Modifier.clip(MaterialTheme.shapes.small)
                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                            .combinedClickable(onClick = { r.atMs?.let(onSeek) }, onLongClick = { onEdit(r) })
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Flag, null, tint = RECORD_RED, modifier = Modifier.size(16.dp))
                        Text(r.atMs?.let(::formatDuration).orEmpty(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQuery: (String) -> Unit,
    found: Int,
    current: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
        TextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_in_call_hint)) },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        if (query.isNotBlank()) {
            Text(
                if (found == 0) "0" else "${current + 1}/$found",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onPrev, enabled = found > 1) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.search_prev)) }
        IconButton(onClick = onNext, enabled = found > 1) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.search_next)) }
    }
}

fun errorText(error: JobError?): Int = when (error) {
    JobError.NoModel -> R.string.transcript_no_model
    JobError.Audio -> R.string.transcript_error_audio
    JobError.Crashed -> R.string.transcript_error_crashed
    JobError.Engine, null -> R.string.transcript_error_engine
}

@Composable
private fun callSubtitle(call: CallEntry): String {
    val locale = LocalConfiguration.current.locales[0]
    val time = SimpleDateFormat("d MMM, HH:mm", locale).format(Date(call.startMs))
    return listOfNotNull(time, call.durationMs?.let(::formatDuration)).joinToString(SEP)
}

private fun plainText(segments: List<Segment>, speakers: Map<Side, String>): String =
    segments.joinToString("\n") { s -> "[${formatDuration(s.startMs)}] " + (s.side?.let { "${speakers.getValue(it)}: " } ?: "") + s.text }

private fun LazyListScope.macItems(mac: MacSync.MacTranscript?, positionMs: Long, onSeek: (Long) -> Unit) {
    when (mac) {
        null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        MacSync.MacTranscript.Pending -> item { Note(R.string.mac_transcript_pending) }
        MacSync.MacTranscript.Empty -> item { Note(R.string.transcript_empty) }
        MacSync.MacTranscript.NotSent -> item { Note(R.string.mac_transcript_not_sent) }
        MacSync.MacTranscript.Unavailable -> item { Note(R.string.mac_transcript_unavailable) }
        is MacSync.MacTranscript.Ready -> {
            val t = mac.transcript
            if (t.summary.isNotBlank()) {
                item {
                    val transcript = remember(t.segments) { t.segments.map { TranscriptSearch.Piece(it.startMs, it.endMs, it.speaker, it.text) } }
                    SummaryCard(t.summary, transcript, onSeek)
                }
            }
            val current = if (positionMs < 0) -1 else t.segments.indexOfLast { it.startMs <= positionMs }
            itemsIndexed(t.segments) { i, seg ->
                val highlighted = i == current
                Row(Modifier.fillMaxWidth().clickable { onSeek(seg.startMs) }) {
                    Text(
                        formatDuration(seg.startMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.width(52.dp).padding(top = 3.dp),
                    )
                    Column {
                        if (seg.speaker.isNotBlank()) {
                            Text(seg.speaker, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            seg.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (highlighted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: Int) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

// Word timestamps mark where the word is recognised, slightly after it starts.
private const val SEEK_LEAD_MS = 300L
private const val LOOP_BEFORE_MS = 1_500L
private const val LOOP_AFTER_MS = 800L

/** From a little before [word] to a little after it; a word ends where the next one starts. */
private fun loopAround(segment: Segment, word: Word): LongRange {
    val next = segment.words.getOrNull(segment.words.indexOf(word) + 1)
    val end = next?.startMs ?: segment.endMs
    return (word.startMs - LOOP_BEFORE_MS).coerceAtLeast(0)..maxOf(end, word.startMs) + LOOP_AFTER_MS
}
private const val HIGHLIGHT_LEAD_MS = 150L
