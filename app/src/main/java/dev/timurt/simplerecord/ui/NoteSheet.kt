package dev.timurt.simplerecord.ui

import androidx.compose.ui.Alignment
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R

/**
 * A note to a moment of a recording in progress (a call or a voice note). The moment is taken when the note is
 * opened, not when it is saved; the text goes into the mark as it is typed, so a recording that ends mid-sentence keeps it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteSheet(
    atMs: Long,
    initialText: String = "",
    onText: (atMs: Long, text: String) -> Unit,
    onNextMark: () -> Long?,
    onDelete: (atMs: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var at by remember { mutableStateOf(atMs) }
    var text by remember { mutableStateOf(initialText) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(at) { focus.requestFocus() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.call_note_at, formatDuration(at)), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    onText(at, it)
                },
                placeholder = { Text(stringResource(R.string.call_note_hint)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    onDelete(at)
                    onDismiss()
                }) { Icon(Icons.Rounded.Delete, stringResource(R.string.mark_delete), tint = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = {
                    onNextMark()?.let {
                        at = it
                        text = ""
                    }
                }) {
                    Icon(Icons.Rounded.Flag, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.call_note_next))
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}
