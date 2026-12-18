package dev.timurt.simplerecord.library.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.text.TranscriptSearch
import dev.timurt.simplerecord.macsync.MacRecord
import dev.timurt.simplerecord.macsync.MacRecordDetail
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.formatDuration
import dev.timurt.simplerecord.ui.shortTitle
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A meeting or a call the Mac recorded itself, in the list among the phone's calls. */
@Composable
fun MacRecordRow(record: MacRecord, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (record.meeting) Icons.Rounded.Groups else Icons.Rounded.Laptop, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(shortTitle(record.title).ifBlank { stringResource(R.string.mac_record_badge) }, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    timeText(record.recordedMs),
                    record.durationMs.takeIf { it > 0 }?.let(::formatDuration),
                    stringResource(R.string.mac_record_badge),
                ).joinToString(SEP),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val people = record.people.map { it.name.ifBlank { it.numbers.firstOrNull().orEmpty() } }.filter(String::isNotBlank)
            if (people.isNotEmpty()) {
                Text(people.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A Mac record on the phone: summary, promises and the text; the sound comes from the Mac once and stays. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MacRecordScreen(vm: LibraryViewModel, id: String, onBack: () -> Unit, onOpenTopic: (String) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var detail by remember(id) { mutableStateOf<MacRecordDetail?>(null) }
    var loaded by remember(id) { mutableStateOf(false) }
    var audio by remember(id) { mutableStateOf<List<File>?>(null) }
    var progress by remember(id) { mutableStateOf<Float?>(null) }
    var audioFailed by remember(id) { mutableStateOf(false) }
    val player by vm.player.state.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val topics by vm.topics.collectAsStateWithLifecycle()
    val recordTopics by vm.recordTopics.collectAsStateWithLifecycle()
    val macTextModel by vm.macTextModel.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val key = "mac:$id"
    LaunchedEffect(id) {
        detail = vm.macRecord(id)
        loaded = true
    }
    val record = detail?.record ?: vm.macRecords.value.firstOrNull { it.id == id }
    // One part has the record's length; the lengths of several are read from the files.
    val start = { files: List<File>, positionMs: Long ->
        vm.player.playFrom(key, files.map { Uri.fromFile(it) }, if (files.size == 1) listOf(record?.durationMs) else files.map { null }, positionMs)
    }
    val play = { positionMs: Long ->
        val files = audio
        val sizes = detail?.audioParts.orEmpty()
        if (files != null) {
            start(files, positionMs)
        } else if (progress == null && sizes.isNotEmpty()) {
            scope.launch {
                progress = 0f
                audioFailed = false
                val got = vm.macRecordAudio(id, sizes) { progress = it }
                progress = null
                audio = got
                if (got == null) audioFailed = true else start(got, positionMs)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            Column(Modifier.weight(1f)) {
                Text(shortTitle(record?.title.orEmpty()), fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                record?.let {
                    Text(
                        listOfNotNull(dateText(it.recordedMs), it.durationMs.takeIf { d -> d > 0 }?.let(::formatDuration)).joinToString(SEP),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val d = detail
            if (d == null) {
                if (loaded) item { Text(stringResource(R.string.mac_record_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                return@LazyColumn
            }
            // What the record is about and who was there share a row; the Mac's work on it comes after.
            item {
                val topicKey = d.record.file?.takeIf { it.isNotBlank() } ?: (Task.MEETING + id)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TopicLine(
                        topics, recordTopics[topicKey],
                        onSet = { vm.setRecordTopic(topicKey, it) }, onCreate = { vm.createTopic(it, topicKey) }, onDismiss = { vm.dismissTopicSuggestion(topicKey) },
                        onOpen = onOpenTopic,
                    )
                    People(d.record.people.map { it.name.ifBlank { it.numbers.firstOrNull().orEmpty() } }.filter(String::isNotBlank), names.values.toSet()) { add, remove ->
                        scope.launch {
                            if (vm.setMacRecordPeople(id, add, remove)) {
                                vm.macRecord(id)?.let { detail = it }
                            } else {
                                Toast.makeText(context, R.string.mac_record_people_failed, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            if (macTextModel != false) {
                item { MacWorkRow(hasSummary = d.summary.isNotBlank(), running = d.work) { work, done -> vm.askMac(id, work, done) } }
            }
            if (d.audioParts.isNotEmpty()) {
                item {
                    AudioBar(
                        playing = player.key == key && player.playing,
                        positionMs = if (player.key == key) player.positionMs else 0,
                        durationMs = if (player.key == key && player.durationMs > 0) player.durationMs else d.record.durationMs,
                        progress = progress,
                        failed = audioFailed,
                        onPlay = { if (player.key == key && player.playing) vm.player.toggle(key, emptyList(), emptyList()) else play(if (player.key == key) player.positionMs else 0) },
                        onSeek = { if (player.key == key) vm.player.seekTo(it) else play(it) },
                    )
                }
            }
            if (d.summary.isNotBlank()) {
                item {
                    val transcript = remember(d.segments) { d.segments.map { TranscriptSearch.Piece(it.startMs, it.endMs, it.speaker, it.text) } }
                    SummaryCard(d.summary, transcript, onSeek = if (d.audioParts.isNotEmpty()) play else null)
                }
            }
            if (d.promises.isNotEmpty()) {
                item { Text(stringResource(R.string.mac_record_promises), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                itemsIndexed(d.promises, key = { i, _ -> "p$i" }) { _, p ->
                    Text(listOf(p.who, p.what).filter(String::isNotBlank).joinToString(": "), style = MaterialTheme.typography.bodyMedium)
                }
            }
            // Silence the Mac cut into a turn of its own has nothing to show.
            val segments = d.segments.filter { it.text.isNotBlank() }
            if (segments.isNotEmpty()) {
                item { Text(stringResource(R.string.mac_record_transcript), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                itemsIndexed(segments, key = { i, _ -> "s$i" }) { i, s ->
                    val current = player.key == key && player.positionMs in s.startMs until s.endMs
                    Column(
                        Modifier.fillMaxWidth()
                            .background(if (current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                            .clickable(enabled = d.audioParts.isNotEmpty()) { play(s.startMs) }
                            .padding(vertical = 4.dp),
                    ) {
                        // The speaker is named where the turn changes, as in a call.
                        val speaker = s.speaker.takeIf { it.isNotBlank() && it != segments.getOrNull(i - 1)?.speaker }
                        Text(listOfNotNull(formatDuration(s.startMs), speaker).joinToString(SEP), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(s.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/**
 * Who was there: a chip each, a cross takes one off; the plus adds someone, with the phone's contacts as hints.
 * [onPick] answers a tap on a chip.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun People(
    people: List<String>,
    contacts: Set<String>,
    onPick: (String) -> Unit = {},
    onChange: (add: List<String>, remove: List<String>) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        people.forEach { name ->
            InputChip(
                selected = false,
                onClick = { onPick(name) },
                label = { Text(name) },
                trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp).clickable { onChange(emptyList(), listOf(name)) }) },
            )
        }
        AssistChip(onClick = { adding = true }, label = { Text(stringResource(R.string.mac_record_add_person)) }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)) })
    }
    if (adding) {
        var text by remember { mutableStateOf("") }
        val hints = contacts.filter { text.isNotBlank() && it.contains(text.trim(), ignoreCase = true) && it !in people }.sorted().take(5)
        val add = { name: String ->
            adding = false
            if (name.isNotBlank()) onChange(listOf(name.trim()), emptyList())
        }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.mac_record_add_person)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text(stringResource(R.string.mac_record_person_hint)) })
                    hints.forEach { h -> Text(h, Modifier.fillMaxWidth().clickable { add(h) }.padding(vertical = 8.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { add(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun AudioBar(playing: Boolean, positionMs: Long, durationMs: Long, progress: Float?, failed: Boolean, onPlay: () -> Unit, onSeek: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = onPlay, enabled = progress == null, modifier = Modifier.widthIn(min = 120.dp)) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (playing) formatDuration(positionMs) else stringResource(R.string.mac_record_listen))
            }
            Spacer(Modifier.width(12.dp))
            if (durationMs > 0) {
                Slider(
                    value = positionMs.coerceIn(0, durationMs).toFloat(),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..durationMs.toFloat(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        progress?.let {
            Text(stringResource(R.string.mac_record_loading, (it * 100).toInt()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
        }
        if (failed) Text(stringResource(R.string.mac_record_audio_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private fun timeText(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun dateText(ms: Long): String = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))
