package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.library.player.Waveform
import dev.timurt.simplerecord.recording.memo.RECORD_RED
import dev.timurt.simplerecord.ui.formatDuration
import kotlin.math.sqrt

/** Player docked at the bottom of a call: a strip with the whole call, or the full controls when [expanded]. */
@Composable
fun CallPlayer(
    wave: Waveform?,
    marks: List<Long>,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    expanded: Boolean,
    playback: LibraryViewModel.Playback,
    onExpand: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onMark: () -> Unit,
    onPlayback: (LibraryViewModel.Playback) -> Unit,
    modifier: Modifier = Modifier,
) {
    var settings by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        if (!expanded) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onExpand(true) }) { Icon(Icons.Rounded.OpenInFull, stringResource(R.string.player_expand)) }
                Overview(wave, marks, positionMs, durationMs, onSeek, Modifier.weight(1f).height(40.dp))
                Spacer(Modifier.width(8.dp))
                PlayButton(playing, 48, onToggle)
            }
        } else {
            // In landscape the full player would cover the text; the big timer goes and the wave gets lower.
            val low = LocalConfiguration.current.screenHeightDp < LOW_SCREEN_DP
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onExpand(false) }) { Icon(Icons.Rounded.CloseFullscreen, stringResource(R.string.player_collapse)) }
                    Spacer(Modifier.weight(1f))
                    if (playback.speed != 1f || playback.skipSilence) {
                        Text(
                            listOfNotNull(
                                speedLabel(playback.speed).takeIf { playback.speed != 1f },
                                stringResource(R.string.player_skip_silence_short).takeIf { playback.skipSilence },
                            ).joinToString("  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                }
                if (!low) {
                    Text(
                        formatDuration(positionMs),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Light,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Window(wave, marks, positionMs, durationMs, onSeek, Modifier.fillMaxWidth().height(if (low) 40.dp else 72.dp))
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(formatDuration(positionMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onMark) { Icon(Icons.Rounded.Flag, stringResource(R.string.dictaphone_mark)) }
                    IconButton(onClick = { onSkip(-SKIP_MS) }) { Icon(Icons.Rounded.Replay5, stringResource(R.string.player_back_5)) }
                    PlayButton(playing, 64, onToggle)
                    IconButton(onClick = { onSkip(SKIP_MS) }) { Icon(Icons.Rounded.Forward5, stringResource(R.string.player_forward_5)) }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.Tune, stringResource(R.string.player_settings)) }
                }
            }
        }
    }
    if (settings) PlaybackDialog(playback, onPlayback) { settings = false }
}

@Composable
private fun PlayButton(playing: Boolean, size: Int, onToggle: () -> Unit) {
    Box(
        Modifier.size(size.dp).shadow(10.dp, CircleShape, ambientColor = RECORD_RED, spotColor = RECORD_RED).background(RECORD_RED, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onToggle, modifier = Modifier.size(size.dp)) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (playing) R.string.action_pause else R.string.action_play),
                tint = Color.White,
                modifier = Modifier.size((size * 0.5f).dp),
            )
        }
    }
}

@Composable
private fun PlaybackDialog(value: LibraryViewModel.Playback, onChange: (LibraryViewModel.Playback) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.player_skip_silence), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.player_skip_silence_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = value.skipSilence, onCheckedChange = { onChange(value.copy(skipSilence = it)) })
                }
                Text(stringResource(R.string.player_speed), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SPEEDS.forEach { s ->
                        FilterChip(selected = value.speed == s, onClick = { onChange(value.copy(speed = s)) }, label = { Text(speedLabel(s)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } },
    )
}

/** The whole call in one strip; tap or drag to seek. */
@Composable
private fun Overview(wave: Waveform?, marks: List<Long>, positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val bar = MaterialTheme.colorScheme.onSurfaceVariant
    val played = MaterialTheme.colorScheme.onSurface
    val seek by rememberUpdatedState(onSeek)
    val total = durationMs.coerceAtLeast(1)
    Canvas(
        modifier
            .pointerInput(total) { detectTapGestures { seek((it.x / size.width * total).toLong()) } }
            .pointerInput(total) { detectHorizontalDragGestures { change, _ -> seek((change.position.x / size.width * total).toLong().coerceIn(0, total)) } },
    ) {
        val step = 3.dp.toPx()
        val bars = (size.width / step).toInt().coerceAtLeast(1)
        val mid = size.height / 2
        val head = positionMs.toFloat() / total * size.width
        val levels = wave?.levels
        val peak = levels?.maxOrNull()?.takeIf { it > 0f } ?: 1f
        for (b in 0 until bars) {
            val x = b * step + step / 2
            val level = if (levels == null || levels.isEmpty()) 0f else {
                val from = (b.toLong() * levels.size / bars).toInt()
                val to = maxOf(from + 1, ((b + 1L) * levels.size / bars).toInt()).coerceAtMost(levels.size)
                var m = 0f
                for (i in from until to) m = maxOf(m, levels[i])
                m
            }
            val h = maxOf(2.dp.toPx(), sqrt(level / peak) * size.height)
            drawLine(if (x <= head) played else bar.copy(alpha = 0.5f), Offset(x, mid - h / 2), Offset(x, mid + h / 2), strokeWidth = step * 0.6f, cap = StrokeCap.Round)
        }
        marks.forEach { m ->
            val x = m.toFloat() / total * size.width
            drawCircle(RECORD_RED, 2.5.dp.toPx(), Offset(x, size.height - 1.dp.toPx()))
        }
        drawLine(RECORD_RED, Offset(head, 0f), Offset(head, size.height), strokeWidth = 2.dp.toPx())
    }
}

/** A window of [WINDOW_MS] around the playhead that scrolls under a fixed red line; drag to scrub. */
@Composable
private fun Window(wave: Waveform?, marks: List<Long>, positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val bar = MaterialTheme.colorScheme.onSurfaceVariant
    val played = MaterialTheme.colorScheme.onSurface
    val seek by rememberUpdatedState(onSeek)
    val position by rememberUpdatedState(positionMs)
    val total = durationMs.coerceAtLeast(1)
    var dragFrom by remember { mutableLongStateOf(0L) }
    var dragged by remember { mutableFloatStateOf(0f) }
    Canvas(
        modifier.pointerInput(total) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragFrom = position
                    dragged = 0f
                },
            ) { change, delta ->
                change.consume()
                dragged += delta
                seek((dragFrom - (dragged / size.width * WINDOW_MS).toLong()).coerceIn(0, total))
            }
        },
    ) {
        val levels = wave?.levels ?: FloatArray(0)
        val peak = levels.maxOrNull()?.takeIf { it > 0f } ?: 1f
        val center = size.width / 2
        val msPerPx = WINDOW_MS.toFloat() / size.width
        val step = 4.dp.toPx()
        val mid = size.height / 2
        val perBar = (step * msPerPx / Waveform.STEP_MS).toInt().coerceAtLeast(1)
        var x = step / 2
        while (x < size.width) {
            val atMs = positionMs + ((x - center) * msPerPx).toLong()
            if (atMs in 0 until total) {
                val from = (atMs / Waveform.STEP_MS).toInt()
                var m = 0f
                for (i in from until minOf(from + perBar, levels.size)) m = maxOf(m, levels[i])
                val h = maxOf(2.dp.toPx(), sqrt(m / peak) * size.height)
                drawLine(if (x <= center) played else bar.copy(alpha = 0.5f), Offset(x, mid - h / 2), Offset(x, mid + h / 2), strokeWidth = step * 0.6f, cap = StrokeCap.Round)
            }
            x += step
        }
        marks.forEach { m ->
            val mx = center + (m - positionMs) / msPerPx
            if (mx in 0f..size.width) drawCircle(RECORD_RED, 3.dp.toPx(), Offset(mx, size.height - 2.dp.toPx()))
        }
        drawLine(RECORD_RED, Offset(center, 0f), Offset(center, size.height), strokeWidth = 2.dp.toPx())
    }
}

private fun speedLabel(speed: Float): String = (if (speed % 1f == 0f) "%.1f" else "%s").format(speed).replace(',', '.') + "x"

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f)
private const val SKIP_MS = 5_000L
private const val WINDOW_MS = 20_000L
private const val LOW_SCREEN_DP = 500
