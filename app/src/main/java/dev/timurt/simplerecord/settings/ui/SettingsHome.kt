package dev.timurt.simplerecord.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.DriveFolderUpload
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.macsync.ui.MacSyncRow
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.Readiness
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.theme.LocalStatusColors

/** Top level of settings: one row per area, each with a short status, details on a subpage. */
@Composable
fun SettingsScreen(
    vm: MainViewModel,
    contentPadding: PaddingValues,
    onRecording: () -> Unit,
    onTranscription: () -> Unit,
    onAfterCall: () -> Unit,
    onImports: () -> Unit,
    onMacSync: () -> Unit,
    onStats: () -> Unit,
    onAbout: () -> Unit,
) {
    val readiness by vm.readiness.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val model by vm.modelState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    val ready = readiness.readiness != Readiness.NotReady
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        OsGroup {
            OsRow(
                title = stringResource(R.string.settings_recording),
                summary = if (ready) stringResource(R.string.status_ready) else readiness.reason?.let { stringResource(it) } ?: stringResource(R.string.status_not_ready),
                icon = Icons.Rounded.Mic,
                iconTint = if (ready) MaterialTheme.colorScheme.primary else LocalStatusColors.current.onWarning,
                chevron = true,
                onClick = onRecording,
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.section_transcription),
                summary = stringResource(
                    when {
                        model != Transcriptions.ModelState.Installed -> R.string.settings_transcription_off
                        settings.transcribeAfterCall -> R.string.settings_transcription_after_call
                        else -> R.string.settings_transcription_charging
                    },
                ),
                icon = Icons.Rounded.RecordVoiceOver,
                chevron = true,
                onClick = onTranscription,
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.section_after_call),
                summary = stringResource(R.string.settings_after_call_summary),
                icon = Icons.Rounded.NotificationsActive,
                chevron = true,
                onClick = onAfterCall,
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.imports_title),
                summary = stringResource(if (settings.importFolder == null && settings.importMemoFolder == null) R.string.imports_summary_off else R.string.imports_summary_on),
                icon = Icons.Rounded.DriveFolderUpload,
                chevron = true,
                onClick = onImports,
            )
        }
        MacSyncRow(vm, onMacSync)
        OsGroup {
            OsRow(
                title = stringResource(R.string.tab_stats),
                summary = stringResource(R.string.settings_stats_summary),
                icon = Icons.Rounded.Insights,
                chevron = true,
                onClick = onStats,
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.about_title),
                summary = stringResource(R.string.about_summary),
                icon = Icons.Rounded.Info,
                chevron = true,
                onClick = onAbout,
            )
        }
    }
}
