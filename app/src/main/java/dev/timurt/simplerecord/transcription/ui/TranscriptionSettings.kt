package dev.timurt.simplerecord.transcription.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.transcription.Transcriptions.ModelState
import dev.timurt.simplerecord.transcription.model.SpeechModel.ImportResult
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.components.ConfirmDialog

@Composable
fun TranscriptionSettings(vm: MainViewModel, onDictionary: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val model by vm.modelState.collectAsStateWithLifecycle()
    val plain by vm.plainState.collectAsStateWithLifecycle()
    var confirmPlainMetered by remember { mutableStateOf(false) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmMetered by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.importModel(uris) }
    val size = { bytes: Long -> Formatter.formatShortFileSize(context, bytes) }

    LaunchedEffect(Unit) {
        vm.importResult.collect { result ->
            val text = when (result) {
                ImportResult.Done -> resources.getString(R.string.model_import_done)
                ImportResult.Cancelled -> resources.getString(R.string.model_download_cancelled)
                ImportResult.NotModel -> resources.getString(R.string.model_import_not_model)
                is ImportResult.Missing -> resources.getString(R.string.model_import_missing, result.names.joinToString())
                is ImportResult.Corrupt -> resources.getString(R.string.model_import_corrupt, result.names.joinToString())
                is ImportResult.Failed -> resources.getString(R.string.model_import_failed)
            }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }

    val installed = model == ModelState.Installed
    val busy = model is ModelState.Importing || model is ModelState.Downloading
    OsGroup {
        when (val m = model) {
            ModelState.Installed -> OsRow(
                title = stringResource(R.string.model_title),
                summary = if (plain == ModelState.Installed) {
                    stringResource(R.string.model_installed_both, size(vm.modelSize + vm.plainSize))
                } else {
                    stringResource(R.string.model_installed, size(vm.modelSize))
                },
                icon = Icons.Rounded.RecordVoiceOver,
                value = stringResource(R.string.value_installed),
            )
            is ModelState.Downloading -> Column {
                OsRow(
                    title = stringResource(R.string.model_downloading_title),
                    summary = if (m.totalBytes > 0) {
                        stringResource(R.string.model_downloading, size(m.readBytes), size(m.totalBytes))
                    } else {
                        stringResource(R.string.model_connecting)
                    },
                    icon = Icons.Rounded.Download,
                    trailing = { TextButton(onClick = vm::cancelModelDownload) { Text(stringResource(R.string.action_cancel)) } },
                )
                val progress = if (m.totalBytes > 0) m.readBytes.toFloat() / m.totalBytes else 0f
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            is ModelState.Importing -> OsRow(
                title = stringResource(R.string.model_title),
                summary = stringResource(R.string.model_importing, size(m.readBytes)),
                icon = Icons.Rounded.RecordVoiceOver,
            )
            ModelState.Missing -> OsRow(
                title = stringResource(R.string.model_download),
                summary = stringResource(R.string.model_download_hint),
                icon = Icons.Rounded.Download,
                value = stringResource(R.string.model_download_size),
                valueColor = MaterialTheme.colorScheme.primary,
                chevron = true,
            ) { if (vm.onMeteredNetwork()) confirmMetered = true else vm.downloadModel() }
        }
        if (installed && plain != ModelState.Installed) {
            OsDivider()
            when (val p = plain) {
                is ModelState.Downloading -> Column {
                    OsRow(
                        title = stringResource(R.string.model_plain_title),
                        summary = if (p.totalBytes > 0) stringResource(R.string.model_downloading, size(p.readBytes), size(p.totalBytes)) else stringResource(R.string.model_connecting),
                        icon = Icons.Rounded.Download,
                        trailing = { TextButton(onClick = vm::cancelModelDownload) { Text(stringResource(R.string.action_cancel)) } },
                    )
                    LinearProgressIndicator(
                        progress = { if (p.totalBytes > 0) p.readBytes.toFloat() / p.totalBytes else 0f },
                        modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                    )
                }
                else -> OsRow(
                    title = stringResource(R.string.model_plain_title),
                    summary = stringResource(R.string.model_plain_hint),
                    icon = Icons.Rounded.Download,
                    value = stringResource(R.string.model_plain_size),
                    valueColor = MaterialTheme.colorScheme.primary,
                    chevron = true,
                ) { if (vm.onMeteredNetwork()) confirmPlainMetered = true else vm.downloadPlainModel() }
            }
        }
        if (!installed) {
            OsDivider()
            OsRow(
                title = stringResource(R.string.model_import),
                summary = stringResource(R.string.model_import_hint),
                icon = Icons.Rounded.FileOpen,
                enabled = !busy,
            ) { picker.launch(arrayOf("*/*")) }
        }
        OsDivider()
        OsRow(
            title = stringResource(R.string.transcribe_after_call),
            summary = stringResource(R.string.transcribe_after_call_hint),
            icon = Icons.Rounded.Bolt,
            enabled = installed,
            trailing = { Switch(checked = settings.transcribeAfterCall, onCheckedChange = vm::setTranscribeAfterCall, enabled = installed) },
            onClick = { vm.setTranscribeAfterCall(!settings.transcribeAfterCall) },
        )
        OsDivider()
        OsRow(
            title = stringResource(R.string.transcribe_on_charging),
            summary = stringResource(R.string.transcribe_on_charging_hint),
            icon = Icons.Rounded.BatteryChargingFull,
            enabled = installed,
            trailing = { Switch(checked = settings.transcribeOnCharging, onCheckedChange = vm::setTranscribeOnCharging, enabled = installed) },
            onClick = { vm.setTranscribeOnCharging(!settings.transcribeOnCharging) },
        )
        if (installed) {
            OsDivider()
            val voice by vm.voiceState.collectAsStateWithLifecycle()
            when (val v = voice) {
                ModelState.Installed -> OsRow(
                    title = stringResource(R.string.voice_model_title),
                    summary = stringResource(R.string.voice_model_installed),
                    icon = Icons.Rounded.RecordVoiceOver,
                    trailing = { TextButton(onClick = vm::deleteVoiceModel) { Text(stringResource(R.string.action_delete)) } },
                )
                is ModelState.Downloading -> Column {
                    OsRow(
                        title = stringResource(R.string.voice_model_title),
                        summary = if (v.totalBytes > 0) stringResource(R.string.model_downloading, size(v.readBytes), size(v.totalBytes)) else stringResource(R.string.model_connecting),
                        icon = Icons.Rounded.Download,
                        trailing = { TextButton(onClick = vm::cancelModelDownload) { Text(stringResource(R.string.action_cancel)) } },
                    )
                    LinearProgressIndicator(
                        progress = { if (v.totalBytes > 0) v.readBytes.toFloat() / v.totalBytes else 0f },
                        modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                    )
                }
                else -> OsRow(
                    title = stringResource(R.string.voice_model_title),
                    summary = stringResource(R.string.voice_model_hint),
                    icon = Icons.Rounded.Download,
                    value = stringResource(R.string.voice_model_size),
                    valueColor = MaterialTheme.colorScheme.primary,
                    chevron = true,
                ) { vm.downloadVoiceModel() }
            }
            OsDivider()
            val words by vm.dictionary.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.loadDictionary() }
            OsRow(
                title = stringResource(R.string.dictionary_title),
                summary = stringResource(if (plain == ModelState.Installed) R.string.dictionary_summary else R.string.dictionary_needs_plain),
                icon = Icons.Rounded.Spellcheck,
                value = words.size.takeIf { it > 0 }?.toString(),
                chevron = true,
                onClick = onDictionary,
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.model_delete),
                icon = Icons.Rounded.Delete,
                iconTint = MaterialTheme.colorScheme.error,
            ) { confirmDelete = true }
        }
    }

    if (confirmMetered) {
        ConfirmDialog(
            stringResource(R.string.model_metered_title), stringResource(R.string.model_metered_text), stringResource(R.string.action_download),
            onConfirm = vm::downloadModel, onDismiss = { confirmMetered = false },
        )
    }

    if (confirmPlainMetered) {
        ConfirmDialog(
            stringResource(R.string.model_metered_title), stringResource(R.string.model_metered_text), stringResource(R.string.action_download),
            onConfirm = vm::downloadPlainModel, onDismiss = { confirmPlainMetered = false },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            stringResource(R.string.model_delete), stringResource(R.string.model_delete_text), stringResource(R.string.action_delete),
            onConfirm = { vm.deleteModel() }, onDismiss = { confirmDelete = false },
        )
    }
}
