package dev.timurt.simplerecord.macsync.ui

import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.macsync.MacSync.PairOutcome
import dev.timurt.simplerecord.macsync.data.MacLink
import dev.timurt.simplerecord.macsync.data.SyncError
import dev.timurt.simplerecord.macsync.net.MacEndpoint
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.about.DESKTOP_URL_FROM_SYNC
import dev.timurt.simplerecord.ui.about.openLink
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.components.SettingsPage
import dev.timurt.simplerecord.ui.components.ConfirmDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MacSyncScreen(vm: MainViewModel, onBack: () -> Unit) {
    val link by vm.macLink.collectAsStateWithLifecycle()
    // Android 17 asks the user before an app may reach devices in the home network.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 37) permission.launch(LOCAL_NETWORK)
    }
    SettingsPage(stringResource(R.string.mac_title), onBack) {
        Text(
            stringResource(R.string.mac_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        val l = link
        if (l == null || l.revoked) Pairing(vm, revoked = l?.revoked == true) else Paired(vm, l)
    }
}

@Composable
private fun Pairing(vm: MainViewModel, revoked: Boolean) {
    val macs by remember { vm.macsInNetwork() }.collectAsState(initial = emptyList())
    var chosen by remember { mutableStateOf<MacEndpoint?>(null) }
    if (revoked) {
        Text(
            stringResource(R.string.mac_revoked),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    OsGroup(stringResource(R.string.mac_in_network)) {
        if (macs.isEmpty()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.mac_searching),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
        macs.forEachIndexed { i, mac ->
            if (i > 0) OsDivider()
            OsRow(title = mac.macName, icon = Icons.Rounded.Computer, chevron = true) { chosen = mac }
        }
    }
    if (!revoked) {
        val uriHandler = LocalUriHandler.current
        OsGroup {
            OsRow(title = stringResource(R.string.mac_get_simple_talk), icon = Icons.AutoMirrored.Rounded.OpenInNew) {
                uriHandler.openLink(DESKTOP_URL_FROM_SYNC)
            }
        }
    }
    chosen?.let { mac -> CodeDialog(vm, mac) { chosen = null } }
}

@Composable
private fun CodeDialog(vm: MainViewModel, mac: MacEndpoint, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(mac.macName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.mac_code_hint))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6); error = null },
                    label = { Text(stringResource(R.string.mac_code)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(stringResource(it)) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.mac_pairing), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = code.length == 6 && !busy, onClick = {
                busy = true
                scope.launch {
                    when (vm.pairMac(mac, code)) {
                        PairOutcome.Paired -> onDismiss()
                        PairOutcome.WrongCode -> error = R.string.mac_code_wrong
                        PairOutcome.Failed -> error = R.string.mac_pair_failed
                    }
                    busy = false
                }
            }) { Text(stringResource(R.string.mac_pair)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Paired(vm: MainViewModel, link: MacLink) {
    var confirmUnpair by remember { mutableStateOf(false) }
    var reach by remember { mutableStateOf<MacSync.Reach?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The Mac comes and goes while the screen is open; a finished pass also says something new about it.
    LaunchedEffect(link.lastSyncAt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                reach = vm.checkMac()
                delay(if (reach == MacSync.Reach.Online) ONLINE_RECHECK_MS else OFFLINE_RECHECK_MS)
            }
        }
    }
    OsGroup {
        OsRow(
            title = link.macName,
            summary = stringResource(
                when (reach) {
                    null -> R.string.mac_checking
                    MacSync.Reach.Online -> R.string.mac_online
                    MacSync.Reach.NotFound -> R.string.mac_offline
                    MacSync.Reach.NoWifi -> R.string.mac_no_wifi
                    MacSync.Reach.Revoked -> R.string.mac_revoked
                },
            ),
            icon = Icons.Rounded.Computer,
        )
        OsDivider()
        OsRow(
            title = stringResource(R.string.mac_send),
            summary = stringResource(R.string.mac_send_hint),
            icon = Icons.Rounded.Upload,
            trailing = { Switch(checked = link.enabled, onCheckedChange = vm::setMacSyncEnabled) },
            onClick = { vm.setMacSyncEnabled(!link.enabled) },
        )
        OsDivider()
        OsRow(
            title = stringResource(R.string.mac_last_sync),
            summary = lastSync(link),
            icon = Icons.Rounded.Schedule,
        )
        OsDivider()
        val progress by vm.macProgress.collectAsStateWithLifecycle()
        val busy = progress !is MacSync.Progress.Idle && progress !is MacSync.Progress.WaitingForWifi
        OsRow(
            title = stringResource(R.string.mac_sync_now),
            summary = macProgressText(progress),
            icon = Icons.Rounded.Sync,
            enabled = link.enabled,
            trailing = if (busy) {
                { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else null,
        ) {
            if (!busy) vm.syncMacNow()
        }
        OsDivider()
        OsRow(title = stringResource(R.string.mac_unpair), icon = Icons.Rounded.LinkOff, iconTint = MaterialTheme.colorScheme.error) {
            confirmUnpair = true
        }
    }
    if (confirmUnpair) {
        ConfirmDialog(
            stringResource(R.string.mac_unpair), stringResource(R.string.mac_unpair_text), stringResource(R.string.mac_unpair_confirm),
            onConfirm = { vm.unpairMac() }, onDismiss = { confirmUnpair = false },
        )
    }
}

@Composable
private fun lastSync(link: MacLink): String {
    if (link.lastSyncAt == 0L) return stringResource(R.string.mac_never)
    val time = DateUtils.getRelativeTimeSpanString(link.lastSyncAt).toString()
    return when (link.lastError) {
        SyncError.MacNotFound -> stringResource(R.string.mac_last_not_found, time)
        SyncError.Network -> stringResource(R.string.mac_last_network, time)
        SyncError.Conflict -> stringResource(R.string.mac_last_conflict, time, link.lastSent)
        null -> stringResource(R.string.mac_last_ok, time, link.lastSent)
    }
}

private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val ONLINE_RECHECK_MS = 60_000L
private const val OFFLINE_RECHECK_MS = 15_000L

/** What a pass to the Mac is doing now, or null when nothing goes on. */
@Composable
fun macProgressText(progress: MacSync.Progress): String? = when (progress) {
    MacSync.Progress.Idle -> null
    MacSync.Progress.WaitingForWifi -> stringResource(R.string.mac_progress_waiting)
    MacSync.Progress.Searching -> stringResource(R.string.mac_progress_searching)
    is MacSync.Progress.Checking -> stringResource(R.string.mac_progress_checking, progress.done, progress.total)
    is MacSync.Progress.Sending -> stringResource(R.string.mac_progress_sending, progress.index, progress.total, (progress.fraction * 100).toInt())
}
