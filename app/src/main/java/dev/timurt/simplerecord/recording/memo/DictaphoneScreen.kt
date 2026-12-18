package dev.timurt.simplerecord.recording.memo

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.EditNote
import dev.timurt.simplerecord.ui.NoteSheet
import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.library.data.CallDeleter
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.ui.components.ConfirmDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.live.LiveTranscription
import dev.timurt.simplerecord.ui.formatDuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.timurt.simplerecord.AppContainer
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sqrt

class DictaphoneViewModel(private val container: AppContainer) : ViewModel() {
    private val dictaphone = container.dictaphone
    val state = dictaphone.session.state
    val paused = dictaphone.mic.paused
    val level = dictaphone.mic.level
    val recordedMs = dictaphone.mic.recordedMs
    val lastKey = dictaphone.lastKey
    val marks = dictaphone.marks
    val live = container.liveText.state
    val modelState = container.transcriptions.modelState

    val recording: Boolean get() = state.value !is RecordingState.Idle

    fun start() = viewModelScope.launch {
        if (recording) return@launch
        dictaphone.start()
        DictaphoneService.start(container.context)
    }

    fun stop() = viewModelScope.launch { dictaphone.stop() }

    fun togglePause() = dictaphone.togglePause()

    fun mark(): Long = dictaphone.mark()

    fun setNote(atMs: Long, text: String) = dictaphone.setNote(atMs, text)

    fun removeMark(atMs: Long) = dictaphone.removeMark(atMs)

    fun setTitle(key: String, title: String) = viewModelScope.launch { container.transcriptions.setTitle(key, title) }

    fun settle() = dictaphone.settle()

    /**
     * Throws the note that just ended away, into the trash.
     * The pass to the Mac starts as soon as the note ends, so the Mac may already have it and is told to delete it too.
     */
    fun discard(key: String) = viewModelScope.launch {
        val call = CallEntry.from(container.recordings.list()).firstOrNull { it.transcriptKey == key } ?: return@launch
        container.callDeleter.delete(call, CallDeleter.Scope.Everywhere)
    }
}

@Composable
fun DictaphoneScreen(vm: DictaphoneViewModel, onStart: () -> Unit, onBack: () -> Unit, onSaved: (key: String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val paused by vm.paused.collectAsStateWithLifecycle()
    val ms by vm.recordedMs.collectAsStateWithLifecycle()
    val lastKey by vm.lastKey.collectAsStateWithLifecycle()
    val marks by vm.marks.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val model by vm.modelState.collectAsStateWithLifecycle()
    var askTitle by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(NoteTab.Text) }
    val haptic = LocalHapticFeedback.current
    // The flag just set: its number and time, shown for a moment.
    var flash by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var lastFlash by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(flash) {
        flash?.let {
            lastFlash = it
            delay(FLASH_MS)
            flash = null
        }
    }
    // The moment the note sheet writes to, with the text it opens with.
    var noteAt by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val levels = remember { mutableStateListOf<Float>() }
    val active = state !is RecordingState.Idle

    // The wave scrolls at a steady pace; a pause draws a flat line, like the system recorder.
    LaunchedEffect(Unit) {
        while (true) {
            levels += if (vm.recording && !vm.paused.value) vm.level.value else 0f
            if (levels.size > WAVE_BARS) levels.removeAt(0)
            delay(WAVE_STEP_MS)
        }
    }
    // The key arrives while the session is still stopping; ask once it is idle.
    LaunchedEffect(lastKey, active) { lastKey?.let { if (askTitle == null && !active) askTitle = it } }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            Row(
                Modifier.weight(1f).height(52.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    // Before the first start the counter still holds the previous note's length.
                    centis(if (active || lastKey != null) ms else 0L),
                    fontSize = 22.sp,
                    // Digits of one width, so the timer does not jitter as it counts.
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    color = if (paused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(14.dp))
                Wave(levels, Modifier.weight(1f).height(28.dp))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Card(
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                NoteTab.entries.forEach { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t },
                        label = {
                            Text(
                                if (t == NoteTab.Text) stringResource(R.string.dictaphone_tab_text)
                                else stringResource(R.string.dictaphone_tab_marks, marks.size),
                            )
                        },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (active && paused) {
                    Text(stringResource(R.string.dictaphone_paused), color = RECORD_RED, style = MaterialTheme.typography.labelLarge)
                }
            }
            when (tab) {
                NoteTab.Text -> LiveText(live, paused, model is Transcriptions.ModelState.Installed, idle = !active && lastKey == null)
                NoteTab.Marks -> MarkList(marks, live.lines, onEdit = { m -> if (active) noteAt = m.atMs to m.note.orEmpty() })
            }
        }
        // A flag is set with the phone in hand, often without looking: say it was set and where.
        androidx.compose.animation.AnimatedVisibility(
            visible = flash != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp),
        ) {
            val (number, at) = flash ?: (lastFlash ?: (0 to 0L))
            // A tap opens the mark itself: caption it, delete it, or just close.
            Row(
                Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.inverseSurface)
                    .clickable {
                        flash = null
                        noteAt = at to ""
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Flag, null, tint = RECORD_RED, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.dictaphone_mark_at, number, formatDuration(at)),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 8.dp),
                )
                Text(
                    stringResource(R.string.dictaphone_mark_caption),
                    color = MaterialTheme.colorScheme.inversePrimary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            // One kind of mark: a tap sets it and offers a caption, a long press goes straight to the caption.
            val canMark = active && !paused
            val markLabel = stringResource(R.string.dictaphone_mark)
            Box(
                Modifier.size(56.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (canMark) 1f else 0.38f))
                    .combinedClickable(
                        enabled = canMark,
                        onClick = {
                            val at = vm.mark()
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            flash = vm.marks.value.size to at
                        },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            noteAt = vm.mark() to ""
                        },
                    )
                    .semantics { contentDescription = markLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Flag, null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = if (canMark) 1f else 0.38f),
                )
            }
            Box(
                Modifier.size(80.dp).shadow(16.dp, CircleShape, ambientColor = RECORD_RED, spotColor = RECORD_RED).background(RECORD_RED, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val label = stringResource(if (active) R.string.dictaphone_stop else R.string.dictaphone_start)
                IconButton(
                    onClick = { if (active) vm.stop() else onStart() },
                    enabled = active || lastKey == null,
                    modifier = Modifier.size(80.dp).semantics { contentDescription = label },
                ) {
                    if (active) Box(Modifier.size(26.dp).background(Color.White, RoundedCornerShape(6.dp)))
                    else Icon(Icons.Rounded.Mic, null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
            FilledTonalIconButton(onClick = vm::togglePause, enabled = active, modifier = Modifier.size(56.dp)) {
                Icon(
                    if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    stringResource(if (paused) R.string.dictaphone_resume else R.string.dictaphone_pause),
                )
            }
        }
    }

    noteAt?.let { (at, initial) ->
        NoteSheet(at, initialText = initial, onText = vm::setNote, onNextMark = { vm.mark() }, onDelete = vm::removeMark, onDismiss = { noteAt = null })
    }

    var confirmDiscard by remember { mutableStateOf<String?>(null) }
    val discard = { key: String ->
        askTitle = null
        confirmDiscard = null
        vm.discard(key)
        vm.settle()
        onBack()
    }
    askTitle?.let { key ->
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.dictaphone_title_ask)) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.dictaphone_title_hint)) },
                )
            },
            // Delete sits at the far left, away from Save; an empty name just saves the note without one.
            confirmButton = {
                Row(Modifier.fillMaxWidth()) {
                    // A note pressed by mistake goes without a question; a long one is asked about once.
                    TextButton(onClick = { if (ms < DISCARD_ASK_MS) discard(key) else confirmDiscard = key }) {
                        Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        if (title.isNotBlank()) vm.setTitle(key, title.trim())
                        askTitle = null
                        vm.settle()
                        onSaved(key)
                    }) { Text(stringResource(R.string.action_save)) }
                }
            },
        )
    }
    confirmDiscard?.let { key ->
        ConfirmDialog(
            stringResource(R.string.dictaphone_discard_ask), stringResource(R.string.dictaphone_discard_text, formatDuration(ms)), stringResource(R.string.action_delete),
            onConfirm = { discard(key) },
            onDismiss = { confirmDiscard = null },
        )
    }
}

@Composable
private fun LiveText(live: LiveTranscription.State, paused: Boolean, installed: Boolean, idle: Boolean) {
    val list = rememberLazyListState()
    val lines = live.lines
    val speaking = live.speaking && !paused
    LaunchedEffect(lines.size, speaking) {
        val last = lines.size + (if (speaking) 1 else 0) - 1
        if (last >= 0) list.animateScrollToItem(last)
    }
    val hint = when {
        idle -> R.string.dictaphone_idle_hint
        !installed -> R.string.dictaphone_live_no_model
        live.lost && lines.isEmpty() -> R.string.dictaphone_live_lost
        !live.running -> null
        !live.ready -> R.string.dictaphone_live_loading
        lines.isEmpty() && !speaking -> R.string.dictaphone_live_waiting
        else -> null
    }
    if (hint != null) {
        Text(
            stringResource(hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp),
        )
        return
    }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(lines) { line ->
            Column {
                Text(formatDuration(line.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                Text(line.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (speaking) {
            item { Text("...", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (live.lost) {
            item {
                Text(
                    stringResource(R.string.dictaphone_live_lost),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MarkList(marks: List<Mark>, lines: List<Segment>, onEdit: (Mark) -> Unit) {
    if (marks.isEmpty()) {
        Text(
            stringResource(R.string.dictaphone_marks_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp),
        )
        return
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(marks) { i, m ->
            Row(Modifier.fillMaxWidth().clickable { onEdit(m) }, verticalAlignment = Alignment.Top) {
                Icon(if (m.note.isNullOrBlank()) Icons.Rounded.Flag else Icons.Rounded.EditNote, null, tint = RECORD_RED, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        stringResource(R.string.dictaphone_mark_at, i + 1, formatDuration(m.atMs)),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (!m.note.isNullOrBlank()) {
                        Text(m.note, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(
                            stringResource(R.string.dictaphone_mark_add_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    lines.lastOrNull { it.startMs <= m.atMs }?.let {
                        Text(it.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private enum class NoteTab { Text, Marks }

/** Recent levels scroll left from the red playhead near the right end, like the system recorder's strip. */
@Composable
private fun Wave(levels: List<Float>, modifier: Modifier) {
    val bar = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        val head = size.width * 0.9f
        val step = head / WAVE_BARS
        val mid = size.height / 2
        levels.reversed().forEachIndexed { i, level ->
            val x = head - (i + 1) * step
            if (x < 0) return@forEachIndexed
            // Square root lifts quiet speech so the wave is readable, as level meters usually do.
            val h = maxOf(2.dp.toPx(), sqrt(level.coerceIn(0f, 1f)) * size.height)
            drawLine(bar, Offset(x, mid - h / 2), Offset(x, mid + h / 2), strokeWidth = step * 0.55f, cap = StrokeCap.Round)
        }
        drawLine(RECORD_RED, Offset(head, 0f), Offset(head, size.height), strokeWidth = 2.dp.toPx())
    }
}

/** mm:ss.cc, like a stopwatch. */
private fun centis(ms: Long): String {
    val m = ms / 60_000
    val s = (ms / 1000) % 60
    val c = (ms / 10) % 100
    return "%02d:%02d.%02d".format(m, s, c)
}

val RECORD_RED = Color(0xFFF2403A)
private const val WAVE_BARS = 48
private const val FLASH_MS = 3_000L
// Up to this length a note is thrown away without a question.
private const val DISCARD_ASK_MS = 30_000L
private const val WAVE_STEP_MS = 80L
