package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.model.RecordTopic
import dev.timurt.simplerecord.core.model.Topic

/**
 * The topic a record is on, as a chip: a tap opens the topic with [onOpen], the pencil changes it; with no topic the
 * chip opens the choice. Under it a proposal with yes and no: the Mac's, or else [byNumber], the one topic the other
 * side of the call is on.
 */
@Composable
fun TopicLine(
    topics: List<Topic>,
    state: RecordTopic?,
    onSet: (String?) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    byNumber: Topic? = null,
    onOpen: ((String) -> Unit)? = null,
) {
    var picking by remember { mutableStateOf(false) }
    val current = state?.topic?.let { id -> topics.firstOrNull { it.id == id } }
    val proposal = state?.proposal?.let { id -> topics.firstOrNull { it.id == id && !it.archived } }
        ?: byNumber?.takeIf { current == null && state?.suggested == null }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val opens = current != null && onOpen != null
        AssistChip(
            onClick = { if (opens) onOpen?.invoke(current!!.id) else picking = true },
            label = { Text(current?.name ?: stringResource(R.string.topic)) },
            leadingIcon = { Icon(Icons.Rounded.Label, null, Modifier.size(18.dp)) },
            trailingIcon = if (opens) {
                { Icon(Icons.Rounded.Edit, stringResource(R.string.topic_change), Modifier.size(18.dp).clickable { picking = true }) }
            } else null,
        )
        if (current == null && proposal != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.topic_suggested, proposal.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onSet(proposal.id) }) { Text(stringResource(R.string.topic_yes)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.topic_no)) }
            }
        }
    }
    if (picking) {
        TopicPicker(topics.filter { !it.archived }, current?.id, onPick = { picking = false; onSet(it) }, onCreate = { picking = false; onCreate(it) }, onDismiss = { picking = false })
    }
}

/** The topics to choose from, none of them, or a new one typed in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicPicker(topics: List<Topic>, selected: String?, onPick: (String?) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.topic), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
            TopicChoice(stringResource(R.string.topic_none), selected == null) { onPick(null) }
            topics.forEach { t -> TopicChoice(t.name, t.id == selected) { onPick(t.id) } }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.topic_new)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onCreate(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.topic_create)) }
            }
        }
    }
}

@Composable
private fun TopicChoice(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
    }
}
