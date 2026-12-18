package dev.timurt.simplerecord.library.ui

import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.core.text.formatPhone
import android.text.format.DateUtils
import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import dev.timurt.simplerecord.core.model.Task
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.timurt.simplerecord.macsync.MacRecord
import dev.timurt.simplerecord.macsync.MacSync
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.about.DESKTOP_URL
import dev.timurt.simplerecord.ui.about.openLink
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.player.PlayerState
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.LinearProgressIndicator
import dev.timurt.simplerecord.ui.theme.LocalChartColors
import dev.timurt.simplerecord.recording.memo.RECORD_RED
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.data.JobState
import dev.timurt.simplerecord.transcription.data.TranscriptJob
import dev.timurt.simplerecord.transcription.data.CallLabel
import androidx.compose.material.icons.rounded.Star
import dev.timurt.simplerecord.ui.formatDuration
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordingsList(
    vm: LibraryViewModel,
    title: @Composable () -> Unit,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onOpenTranscript: (String) -> Unit,
    onOpenMacRecord: (String) -> Unit = {},
    onOpenTrash: () -> Unit = {},
    /** False while the header shows a call or a problem: a hint waits until then. */
    hintsAllowed: Boolean = true,
) {
    val trash by vm.trash.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val macRecords by vm.macRecords.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val calls by vm.calls.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val months by vm.months.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val macLinked by vm.macLinked.collectAsStateWithLifecycle()
    val asked by vm.asked.collectAsStateWithLifecycle()
    val byTranscript by vm.callsByTranscript.collectAsStateWithLifecycle()
    val desktopHint by vm.desktopHint.collectAsStateWithLifecycle()
    val selecting = selected.isNotEmpty()
    val rows = rememberRowState(vm)
    var confirmDelete by remember { mutableStateOf(false) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onDeleteConsent(it.resultCode == Activity.RESULT_OK)
    }
    BackHandler(enabled = selecting) { vm.clearSelection() }

    LifecycleResumeEffect(Unit) {
        vm.reload()
        onPauseOrDispose { }
    }

    Box(Modifier.fillMaxSize()) {
    // The title scrolls away with the list and search with the filters takes its place at the top;
    // back at the start of the list the title is there again. The status bar stays outside the list.
    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            // The record button floats over the end of the list.
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
    ) {
        item { title() }
        item { header() }
        if (desktopHint && hintsAllowed) item(key = "desktop-hint") { DesktopHint(onDone = vm::dismissDesktopHint) }
        stickyHeader {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = vm::setQuery,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedBorderColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent,
                    ),
                )
                // Words in search can also go to the Mac as a question about what was said.
                if (macLinked && query.isNotBlank() && asked?.question != query.trim()) AskButton(query.trim()) { vm.ask(query) }
                FilterBar(filter, months, vm::setFilter)
            }
        }
        asked?.let { a ->
            item(key = "ask") {
                AskCard(a, canPlay = { s -> s.file != null && byTranscript.containsKey(s.file) }) { s ->
                    val call = s.file?.let(byTranscript::get) ?: return@AskCard
                    s.atMs?.let { vm.cue(call, (it - ASK_SEEK_LEAD_MS).coerceAtLeast(0)) }
                    onOpenTranscript(call.key)
                }
            }
        }
        val list = calls
        when {
            list == null -> Unit
            list.isEmpty() && macRecords.isEmpty() && (filter.isActive || query.isNotBlank()) -> item {
                Text(
                    stringResource(R.string.filter_nothing_found),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    textAlign = TextAlign.Center,
                )
            }
            list.isEmpty() && macRecords.isEmpty() -> item { EmptyState() }
            else -> recordDays(
                list, macRecords, rows,
                onPlay = vm::toggle,
                onOpen = { rec -> if (selecting) vm.toggleSelected(rec) else onOpenTranscript(rec.key) },
                onSelect = vm::toggleSelected,
                onStop = { vm.player.stop() },
                onOpenMac = onOpenMacRecord,
            )
        }
        if (trash.isNotEmpty()) {
            item(key = "trash") {
                TextButton(onClick = onOpenTrash, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.trash_entry, trash.size)) }
            }
        }
    }
    if (selecting) {
        SelectionBar(
            count = selected.size,
            macLinked = macLinked,
            onClose = vm::clearSelection,
            onSelectAll = { vm.selectAll(calls.orEmpty()) },
            onShare = { vm.shareSelectedIntent()?.let(context::startActivity) },
            onSendToMac = {
                scope.launch {
                    Toast.makeText(context, sendOutcomeText(context, vm.sendSelectedToMac()), Toast.LENGTH_LONG).show()
                }
            },
            onDelete = { confirmDelete = true },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = contentPadding.calculateTopPadding()),
        )
    }
    }
    if (confirmDelete) {
        DeleteDialog(
            pluralStringResource(R.plurals.delete_selected_text, selected.size, selected.size),
            macLinked,
            onDelete = { everywhere ->
                confirmDelete = false
                scope.launch {
                    val batch = vm.deleteSelected(everywhere)
                    batch.consent?.let { consent.launch(IntentSenderRequest.Builder(it).build()) }
                    if (batch.failed > 0) Toast.makeText(context, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** What a row of a call needs besides the call itself; the same on every list of calls. */
internal class RowState(
    val names: Map<String, String>,
    val labels: Map<String, CallLabel>,
    val jobs: Map<String, TranscriptJob>,
    val previews: Map<String, String>,
    val player: PlayerState,
    val selected: Set<String>,
)

@Composable
internal fun rememberRowState(vm: LibraryViewModel): RowState {
    val names by vm.names.collectAsStateWithLifecycle()
    val labels by vm.labels.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val previews by vm.previews.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    return RowState(names, labels, jobs, previews, player, selected)
}

/** Calls and the Mac's own records by day, newest first; the Mac's meetings go in among the calls of their day. */
internal fun LazyListScope.recordDays(
    calls: List<CallEntry>,
    macs: List<MacRecord>,
    rows: RowState,
    onPlay: (CallEntry) -> Unit,
    onOpen: (CallEntry) -> Unit,
    onSelect: (CallEntry) -> Unit,
    onStop: () -> Unit,
    onOpenMac: (String) -> Unit,
) {
    val macByDay = macs.groupBy { dayLabelKey(it.recordedMs) }
    val callsByDay = calls.groupBy { dayLabelKey(it.startMs) }
    (callsByDay.keys + macByDay.keys).sortedDescending().forEach { dayKey ->
        val day = callsByDay[dayKey].orEmpty()
        val dayMacs = macByDay[dayKey].orEmpty()
        val dayMs = day.firstOrNull()?.startMs ?: dayMacs.first().recordedMs
        item(key = "day-$dayKey") {
            OsGroup(dayLabel(dayMs), Modifier.padding(top = 12.dp)) {
                val entries = (day.map { it.startMs to it } + dayMacs.map { it.recordedMs to it }).sortedByDescending { it.first }.map { it.second }
                entries.forEachIndexed { index, row ->
                    if (index > 0) OsDivider(startIndent = 72.dp)
                    if (row is MacRecord) {
                        MacRecordRow(row) { onOpenMac(row.id) }
                        return@forEachIndexed
                    }
                    val rec = row as CallEntry
                    val transcriptKey = rec.transcriptKey
                    val memo = rec.info?.direction == CallDirection.Memo
                    RecordingRow(
                        call = rec,
                        name = rows.labels[transcriptKey]?.title
                            ?: if (memo) stringResource(R.string.direction_memo) else rec.info?.number?.let(rows.names::get),
                        job = rows.jobs[transcriptKey],
                        label = rows.labels[transcriptKey],
                        preview = rows.previews[transcriptKey],
                        player = rows.player,
                        selected = rec.key in rows.selected,
                        onPlay = { onPlay(rec) },
                        onOpen = { onOpen(rec) },
                        onSelect = { onSelect(rec) },
                        onStop = onStop,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    macLinked: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onShare: () -> Unit,
    onSendToMac: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.action_cancel)) }
            Text(stringResource(R.string.selected_count, count), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = onSelectAll) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.action_select_all)) }
            IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, stringResource(R.string.action_share_recording)) }
            if (macLinked) IconButton(onClick = onSendToMac) { Icon(Icons.Rounded.Laptop, stringResource(R.string.action_send_to_mac)) }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
        }
    }
}

fun sendOutcomeText(context: Context, outcome: MacSync.SendOutcome): String = when (outcome) {
    is MacSync.SendOutcome.Done -> when {
        outcome.failed > 0 -> context.getString(R.string.mac_send_failed_some, outcome.sent, outcome.failed)
        outcome.sent == 0 -> context.getString(R.string.mac_send_already)
        else -> context.resources.getQuantityString(R.plurals.mac_send_done, outcome.sent, outcome.sent)
    }
    MacSync.SendOutcome.NotPaired -> context.getString(R.string.mac_send_not_paired)
    MacSync.SendOutcome.MacNotFound -> context.getString(R.string.mac_send_not_found)
    MacSync.SendOutcome.Busy -> context.getString(R.string.mac_send_busy)
}

@Composable
private fun RecordingRow(
    call: CallEntry,
    name: String?,
    job: TranscriptJob?,
    label: CallLabel?,
    preview: String?,
    player: PlayerState,
    selected: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
    onStop: () -> Unit,
) {
    val info = call.info
    val isCurrent = player.key == call.key
    val playing = isCurrent && player.playing
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                selected -> Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary)
                }
                info?.direction == CallDirection.Memo -> MemoAvatar()
                else -> Avatar(name)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name ?: callTitle(call, emptyMap(), stringResource(R.string.unknown_number)),
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (label?.starred == true) {
                        Icon(Icons.Rounded.Star, stringResource(R.string.label_starred), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp).size(16.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DirectionIcon(info?.direction ?: CallDirection.Unknown)
                    Text(
                        listOfNotNull(timeOf(call.startMs), call.durationMs?.let(::formatDuration)).joinToString(SEP),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (label?.isSpam == true) SpamLine(label) else TranscriptLine(job, preview, onOpen)
                if (call.parts.size > 1 || call.interrupted) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        if (call.parts.size > 1) SmallChip(pluralStringResource(R.plurals.badge_parts, call.parts.size, call.parts.size))
                        if (call.interrupted) SmallChip(stringResource(R.string.badge_incomplete))
                    }
                }
            }
            FilledTonalIconButton(onClick = onPlay) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (playing) R.string.action_pause else R.string.action_play),
                )
            }
        }
        if (isCurrent && player.durationMs > 0) {
            // A paused call keeps its place in the list until it is stopped here.
            Row(Modifier.fillMaxWidth().padding(start = 56.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(
                    progress = { (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatDuration(player.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
                IconButton(onClick = onStop, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.action_stop_playback), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Initials on a colour picked from the name, like the system dialer; a person icon for unknown numbers. */
@Composable
fun Avatar(name: String?, size: Int = 40) {
    val palette = AVATAR_COLORS
    if (name == null) {
        Box(Modifier.size(size.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size((size * 0.55f).dp))
        }
        return
    }
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
    Box(Modifier.size(size.dp).background(palette[Math.floorMod(name.hashCode(), palette.size)], CircleShape), contentAlignment = Alignment.Center) {
        Text(initials, color = Color.White, fontSize = (size * 0.4f).sp)
    }
}

@Composable
private fun MemoAvatar() {
    Box(Modifier.size(40.dp).background(RECORD_RED.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Mic, null, tint = RECORD_RED, modifier = Modifier.size(22.dp))
    }
}

private val AVATAR_COLORS = listOf(
    Color(0xFF5B7FD6), Color(0xFF4FA88B), Color(0xFFD9824A), Color(0xFFB65FA8), Color(0xFF6C8A9B), Color(0xFFC9604F),
)

@Composable
internal fun DirectionIcon(direction: CallDirection) {
    val chart = LocalChartColors.current
    val (icon, tint, description) = when (direction) {
        CallDirection.Incoming -> Triple(Icons.AutoMirrored.Rounded.CallReceived, chart.incoming, R.string.direction_incoming)
        CallDirection.Outgoing -> Triple(Icons.AutoMirrored.Rounded.CallMade, chart.outgoing, R.string.direction_outgoing)
        CallDirection.Unknown -> Triple(Icons.Rounded.Call, MaterialTheme.colorScheme.onSurfaceVariant, R.string.direction_unknown)
        CallDirection.Memo -> Triple(Icons.Rounded.Mic, MaterialTheme.colorScheme.primary, R.string.direction_memo)
    }
    Icon(icon, stringResource(description), tint = tint, modifier = Modifier.padding(end = 4.dp).size(14.dp))
}

@Composable
private fun TranscriptLine(job: TranscriptJob?, preview: String?, onOpen: () -> Unit) {
    val text = when (job?.state) {
        JobState.Done -> preview
        JobState.Running -> stringResource(R.string.transcript_running, (job.progress * 100).toInt())
        JobState.Queued -> stringResource(R.string.transcript_queued)
        // Text that stopped short of the end is still text, not a failure.
        JobState.Failed -> stringResource(if (preview != null) R.string.transcript_partial_short else R.string.transcript_failed_short)
        null -> null
    } ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (job?.state == JobState.Failed && preview == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp).clickable(onClick = onOpen),
    )
}

@Composable
private fun SpamLine(label: CallLabel) {
    val reasons = label.reasons.joinToString(", ")
    Text(
        if (label.userSpam == true || reasons.isEmpty()) stringResource(R.string.label_spam) else stringResource(R.string.label_spam_because, reasons),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp),
    )
}

fun callTitle(call: CallEntry, names: Map<String, String>, unknown: String): String = displayName(call.info?.number, names, unknown)

@Composable
private fun SmallChip(text: String) {
    AssistChip(
        onClick = {},
        label = { Text(text, style = MaterialTheme.typography.labelSmall) },
        modifier = Modifier.height(24.dp),
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        border = null,
    )
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(top = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Either button puts it away for good. */
@Composable
private fun DesktopHint(onDone: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 4.dp)) {
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Laptop, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.desktop_hint_text), style = MaterialTheme.typography.bodyLarge)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDone) { Text(stringResource(R.string.action_dont_show)) }
                TextButton(onClick = { if (uriHandler.openLink(DESKTOP_URL)) onDone() }) { Text(stringResource(R.string.action_take_a_look)) }
            }
        }
    }
}

private fun timeOf(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun dayLabelKey(ms: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ms))

@Composable
private fun dayLabel(ms: Long): String = when {
    DateUtils.isToday(ms) -> stringResource(R.string.day_today)
    DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.day_yesterday)
    else -> SimpleDateFormat("d MMMM, EEEE", LocalConfiguration.current.locales[0]).format(Date(ms))
}

// Word times lag a little behind the word itself.
private const val ASK_SEEK_LEAD_MS = 300L
