package dev.timurt.simplerecord.ui

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.ui.theme.LocalStatusColors
import kotlinx.coroutines.delay

enum class Readiness { Ready, StartsOnCall, NotReady }

private const val CAPTION_OFFER_MS = 4_000L

@Composable
fun StatusCard(
    state: RecordingState,
    readiness: Readiness,
    notReadyReason: String?,
    describeFailure: (RecordingState.Failed) -> String,
    onFix: () -> Unit,
    modifier: Modifier = Modifier,
    marks: Int = 0,
    /** Marks this moment of the call; returns its time, null when nothing records yet. */
    onMark: (() -> Long?)? = null,
    /** Opens the caption of the mark at the given time. */
    onCaption: ((Long) -> Unit)? = null,
) {
    val status = LocalStatusColors.current
    // When all is well the badge next to the title says so; the card is for recording and for problems.
    if (state is RecordingState.Idle && readiness != Readiness.NotReady) return
    val (container, content) = when {
        state is RecordingState.Recording -> status.recording to status.onRecording
        state is RecordingState.Failed -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        state !is RecordingState.Idle -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        readiness == Readiness.NotReady -> status.warning to status.onWarning
        else -> status.ready to status.onReady
    }
    val fixable = state is RecordingState.Idle && readiness == Readiness.NotReady
    Card(
        modifier = modifier.fillMaxWidth().then(if (fixable) Modifier.clickable(onClick = onFix) else Modifier),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            when (state) {
                is RecordingState.Recording -> RecordingDot(content)
                is RecordingState.Failed -> StatusIcon(Icons.Rounded.ErrorOutline)
                RecordingState.Idle -> StatusIcon(if (readiness == Readiness.NotReady) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircle)
                else -> StatusIcon(Icons.Rounded.HourglassTop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                when (state) {
                    is RecordingState.Recording -> {
                        Text(stringResource(R.string.state_recording), style = MaterialTheme.typography.titleMedium)
                        Text(elapsed(state.sinceMs), style = MaterialTheme.typography.headlineSmall)
                    }
                    is RecordingState.Failed -> {
                        Text(
                            stringResource(if (state.retryInMs != null) R.string.state_interrupted_retrying else R.string.state_not_recording),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(describeFailure(state), style = MaterialTheme.typography.bodyMedium)
                    }
                    is RecordingState.Starting -> Text(stringResource(R.string.state_starting), style = MaterialTheme.typography.titleMedium)
                    is RecordingState.Stopping -> Text(stringResource(R.string.state_stopping), style = MaterialTheme.typography.titleMedium)
                    RecordingState.Idle -> {
                        val title = when (readiness) {
                            Readiness.Ready -> R.string.status_ready
                            Readiness.StartsOnCall -> R.string.status_starts_on_call
                            Readiness.NotReady -> R.string.status_not_ready
                        }
                        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                        val hint = if (readiness == Readiness.NotReady) notReadyReason else stringResource(R.string.status_ready_hint)
                        if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (fixable) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = stringResource(R.string.action_fix))
            }
        }
        if (state is RecordingState.Recording && onMark != null && onCaption != null) {
            val haptic = LocalHapticFeedback.current
            // The mark just set: "Caption" next to the button for a few seconds.
            var recent by remember { mutableStateOf<Long?>(null) }
            LaunchedEffect(recent) {
                if (recent != null) {
                    delay(CAPTION_OFFER_MS)
                    recent = null
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A tap marks, a long press marks and opens the caption at once.
                Row(
                    Modifier.clip(CircleShape)
                        .combinedClickable(
                            onClick = {
                                onMark()?.let {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    recent = it
                                }
                            },
                            onLongClick = {
                                onMark()?.let {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCaption(it)
                                }
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Flag, null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.call_mark), modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
                recent?.let { at ->
                    TextButton(
                        onClick = {
                            recent = null
                            onCaption(at)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = content),
                    ) {
                        Icon(Icons.Rounded.EditNote, null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.call_mark_caption, formatDuration(at)), modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (marks > 0) {
                    Text(
                        stringResource(R.string.call_marks_count, marks),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp))
}

@Composable
private fun RecordingDot(color: Color) {
    val alpha by rememberInfiniteTransition(label = "rec").animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "rec-alpha",
    )
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(16.dp).alpha(alpha).background(color, CircleShape))
    }
}

@Composable
private fun elapsed(sinceMs: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sinceMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    return formatDuration((now - sinceMs).coerceAtLeast(0))
}

/** Green "Ready" next to the title while the app waits for calls; problems get the big card instead. */
@Composable
fun ReadyBadge(readiness: Readiness, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val status = LocalStatusColors.current
    val full = stringResource(if (readiness == Readiness.Ready) R.string.status_ready else R.string.status_starts_on_call)
    Row(
        modifier
            .clip(CircleShape)
            .background(status.ready)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = full }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(status.onReady, CircleShape))
        Text(
            stringResource(R.string.status_ready_short),
            style = MaterialTheme.typography.labelLarge,
            color = status.onReady,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
