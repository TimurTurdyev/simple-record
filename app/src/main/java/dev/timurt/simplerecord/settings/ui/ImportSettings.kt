package dev.timurt.simplerecord.settings.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallReceived
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.library.imports.ImportRegistry
import dev.timurt.simplerecord.library.imports.sameFolder
import dev.timurt.simplerecord.onboarding.OemGuide
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.ConfirmDialog
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.theme.LocalStatusColors
import kotlinx.coroutines.launch

/** Recordings the phone's own dialer and voice recorder made, brought into the list. */
@Composable
fun ImportSettings(vm: MainViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var last by remember { mutableStateOf<ImportRegistry.Summary?>(null) }
    var logGranted by remember { mutableStateOf(false) }
    var overlap by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var noWriteAccess by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        logGranted = context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        refresh++
        onPauseOrDispose { }
    }
    val running by vm.importing.collectAsStateWithLifecycle()
    // The run goes on in its own scope: on coming back the screen picks up both the state and the result.
    LaunchedEffect(refresh, running) { if (!running) last = vm.lastImport() }
    val folder = settings.importFolder
    val memoFolder = settings.importMemoFolder
    val callLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            overlap = conflicts(uri, memoFolder)
            if (!overlap) vm.setImportFolder(uri)
        }
    }
    val memoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            overlap = conflicts(uri, folder)
            if (!overlap) vm.setImportMemoFolder(uri)
        }
    }
    val logLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { logGranted = it }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.imports_intro), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(OemGuide.importHint(OemGuide.current())),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val folderName by produceState<String?>(null, folder) { value = folder?.let { vm.importFolderName(it) ?: it.lastPathSegment } }
        val memoName by produceState<String?>(null, memoFolder) { value = memoFolder?.let { vm.importFolderName(it) ?: it.lastPathSegment } }
        OsGroup(stringResource(R.string.imports_section_folder)) {
            FolderRows(
                title = stringResource(R.string.imports_folder),
                icon = Icons.Rounded.Call,
                folder = folder,
                name = folderName,
                busy = busy,
                onPick = { callLauncher.launch(folder) },
                onClear = vm::clearImportFolder,
            )
            OsDivider()
            FolderRows(
                title = stringResource(R.string.imports_folder_memo),
                icon = Icons.Rounded.Mic,
                folder = memoFolder,
                name = memoName,
                busy = busy,
                onPick = { memoLauncher.launch(memoFolder) },
                onClear = vm::clearImportMemoFolder,
            )
        }
        if (overlap) {
            Text(
                stringResource(R.string.imports_folder_overlap),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (folder != null || memoFolder != null) {
            OsGroup(stringResource(R.string.imports_section_run)) {
                OsRow(
                    title = stringResource(R.string.imports_auto),
                    summary = stringResource(R.string.imports_auto_hint),
                    icon = Icons.Rounded.Sync,
                    trailing = { Switch(checked = settings.importAuto, onCheckedChange = vm::setImportAuto) },
                    onClick = { vm.setImportAuto(!settings.importAuto) },
                )
                OsDivider()
                OsRow(
                    title = stringResource(if (running) R.string.imports_running else R.string.imports_now),
                    icon = Icons.Rounded.Download,
                    enabled = !running && !busy,
                    onClick = { scope.launch { vm.importNow()?.let { last = it } } },
                )
                last?.let { s ->
                    OsDivider()
                    OsRow(
                        title = stringResource(R.string.imports_last),
                        summary = if (s.found == 0) {
                            stringResource(R.string.imports_last_none)
                        } else {
                            stringResource(R.string.imports_last_summary, s.found, s.imported, s.skipped, s.failed)
                        },
                        icon = Icons.Rounded.History,
                        value = DateUtils.getRelativeTimeSpanString(s.atMs).toString(),
                    )
                }
            }
        }

        if (folder != null || memoFolder != null) {
            val size by produceState<Long?>(null, folder, memoFolder, last) { value = vm.importSourcesSize() }
            OsGroup(stringResource(R.string.imports_section_originals)) {
                OsRow(
                    title = stringResource(R.string.imports_originals_size),
                    icon = Icons.Rounded.Storage,
                    value = size?.let { Formatter.formatFileSize(context, it) },
                )
                OsDivider()
                OsRow(
                    title = stringResource(R.string.imports_delete_originals),
                    summary = stringResource(R.string.imports_delete_originals_hint),
                    icon = Icons.Rounded.DeleteSweep,
                    trailing = {
                        Switch(
                            checked = settings.importDeleteOriginals,
                            onCheckedChange = { on -> if (on) confirmDelete = true else vm.setImportDeleteOriginals(false) },
                        )
                    },
                    onClick = { if (settings.importDeleteOriginals) vm.setImportDeleteOriginals(false) else confirmDelete = true },
                )
            }
            if (noWriteAccess) {
                Text(
                    stringResource(R.string.imports_delete_no_access),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (folder != null) {
            OsGroup(stringResource(R.string.imports_section_details)) {
                OsRow(
                    title = stringResource(R.string.imports_call_log),
                    summary = if (logGranted) null else stringResource(R.string.imports_call_log_hint),
                    icon = Icons.Rounded.CallReceived,
                    value = stringResource(if (logGranted) R.string.value_allowed else R.string.action_allow),
                    valueColor = if (logGranted) LocalStatusColors.current.onReady else MaterialTheme.colorScheme.primary,
                    chevron = !logGranted,
                    onClick = if (logGranted) null else ({ logLauncher.launch(Manifest.permission.READ_CALL_LOG) }),
                )
            }
        }

        Text(
            stringResource(R.string.imports_mac_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.imports_delete_confirm_title),
            text = stringResource(R.string.imports_delete_confirm_text),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                noWriteAccess = !vm.canDeleteOriginals()
                if (!noWriteAccess) vm.setImportDeleteOriginals(true)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun FolderRows(
    title: String,
    icon: ImageVector,
    folder: Uri?,
    name: String?,
    busy: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    OsRow(
        title = title,
        summary = name ?: stringResource(R.string.imports_folder_none),
        icon = icon,
        value = stringResource(R.string.action_choose),
        chevron = true,
        enabled = !busy,
        onClick = onPick,
    )
    if (folder != null) {
        OsDivider()
        OsRow(
            title = stringResource(R.string.imports_folder_clear),
            icon = Icons.Rounded.Close,
            enabled = !busy,
            onClick = onClear,
        )
    }
}

/** One folder cannot hold both kinds at once; a folder inside another one is fine, each source walks its own. */
private fun conflicts(picked: Uri, other: Uri?) = other != null && picked.sameFolder(other)
