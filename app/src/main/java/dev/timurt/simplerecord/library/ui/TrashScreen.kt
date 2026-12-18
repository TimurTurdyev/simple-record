package dev.timurt.simplerecord.library.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.library.data.CallDeleter
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.components.ConfirmDialog
import dev.timurt.simplerecord.ui.formatDuration
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Calls deleted in the last 30 days: each can come back or go for good. */
@Composable
fun TrashScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val trash by vm.trash.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { vm.onTrashConsent(it.resultCode == Activity.RESULT_OK) }
    var confirmPurge by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadTrash() }
    val run = { action: suspend () -> CallDeleter.Batch ->
        scope.launch { action().consent?.let { consent.launch(IntentSenderRequest.Builder(it).build()) } }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
            Text(stringResource(R.string.trash_title), fontSize = 20.sp, modifier = Modifier.weight(1f))
            if (trash.isNotEmpty()) TextButton(onClick = { confirmPurge = true }) { Text(stringResource(R.string.trash_purge_all), color = MaterialTheme.colorScheme.error) }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text(stringResource(if (trash.isEmpty()) R.string.trash_empty else R.string.trash_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(trash, key = { it.call.key }) { t ->
                val call = t.call
                val memo = call.info?.direction == CallDirection.Memo
                val name = if (memo) stringResource(R.string.direction_memo) else callTitle(call, names, stringResource(R.string.unknown_number))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(if (memo) null else call.info?.number?.let(names::get))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val left = t.expiresMs?.let { ((it - System.currentTimeMillis()) / DAY_MS).coerceAtLeast(0).toInt() }
                        Text(
                            listOfNotNull(
                                SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(call.startMs)),
                                call.durationMs?.let(::formatDuration),
                                left?.let { stringResource(R.string.trash_days_left, it) },
                            ).joinToString(SEP),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { run { vm.restore(listOf(call)) } }) { Text(stringResource(R.string.trash_restore)) }
                }
            }
        }
    }
    if (confirmPurge) {
        ConfirmDialog(
            stringResource(R.string.trash_purge_all) + "?", stringResource(R.string.trash_purge_text), stringResource(R.string.trash_purge),
            onConfirm = { run { vm.purge(trash.map { it.call }) } },
            onDismiss = { confirmPurge = false },
        )
    }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L
