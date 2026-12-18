package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R

/** Into the trash; with a Mac it asks whether the Mac drops the call too or keeps it. */
@Composable
fun DeleteDialog(text: String, macLinked: Boolean, onDelete: (everywhere: Boolean) -> Unit, onDismiss: () -> Unit) {
    val pick = { everywhere: Boolean ->
        onDismiss()
        onDelete(everywhere)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                if (macLinked) Text(stringResource(R.string.delete_everywhere_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (macLinked) {
                    TextButton(onClick = { pick(true) }) { Text(stringResource(R.string.delete_everywhere), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { pick(false) }) { Text(stringResource(R.string.delete_here)) }
                } else {
                    TextButton(onClick = { pick(false) }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}
