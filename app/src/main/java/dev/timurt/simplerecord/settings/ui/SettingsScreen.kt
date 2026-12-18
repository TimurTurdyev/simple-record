package dev.timurt.simplerecord.settings.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SettingsPhone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiProtectedSetup
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.WifiCalling
import androidx.compose.material3.Switch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.shell.ShellStatus
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.detection.DetectionMode
import dev.timurt.simplerecord.onboarding.SetupChecks
import dev.timurt.simplerecord.recording.policy.CaptureEngine
import dev.timurt.simplerecord.recording.policy.CapturePolicy
import dev.timurt.simplerecord.recording.policy.CapturePrefs
import dev.timurt.simplerecord.recording.policy.CellularSource
import dev.timurt.simplerecord.recording.policy.WifiCallingSource
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.theme.LocalStatusColors

/** Everything about getting calls recorded: launcher, permissions, folder, call detection. */
@Composable
fun RecordingSettingsContent(vm: MainViewModel, onShellDetails: () -> Unit) {
    val context = LocalContext.current
    val setup by vm.setup.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val shellStatus by vm.shellStatus.collectAsStateWithLifecycle()
    val adbPaired by vm.adbPaired.collectAsStateWithLifecycle()
    val wirelessOn by vm.wirelessDebuggingOn.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setFolder(uri)
    }
    val openWirelessDebugging = {
        SetupChecks.openWirelessDebugging(context)
        Unit
    }
    val launcherReady = adbPaired && wirelessOn
    val done = LocalStatusColors.current.onReady
    val pending = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurfaceVariant

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        OsGroup(stringResource(R.string.section_launch)) {
            OsRow(
                title = stringResource(R.string.step_wireless_debugging),
                summary = if (launcherReady) null else stringResource(if (adbPaired) R.string.wireless_debugging_off_hint else R.string.wireless_debugging_hint),
                icon = Icons.Rounded.Wifi,
                value = stringResource(
                    when {
                        !adbPaired -> R.string.value_not_paired
                        wirelessOn -> R.string.value_on
                        else -> R.string.value_off
                    },
                ),
                valueColor = if (launcherReady) idle else pending,
                chevron = true,
                enabled = !busy,
            ) {
                if (!adbPaired) vm.startPairing()
                openWirelessDebugging()
            }
            OsDivider()
            OsRow(
                title = stringResource(R.string.step_shell),
                summary = if (shellStatus == ShellStatus.Running) null else stringResource(if (launcherReady) R.string.shell_hint_ready else R.string.shell_hint_waiting),
                icon = Icons.Rounded.Memory,
                value = stringResource(
                    when (shellStatus) {
                        ShellStatus.Running -> R.string.value_running
                        ShellStatus.Starting -> R.string.value_starting
                        ShellStatus.Stopped -> if (launcherReady) R.string.action_start else R.string.value_stopped
                    },
                ),
                valueColor = when {
                    shellStatus == ShellStatus.Running -> done
                    launcherReady -> pending
                    else -> idle
                },
                chevron = shellStatus == ShellStatus.Running,
                enabled = !busy && (shellStatus == ShellStatus.Running || launcherReady),
                onClick = when {
                    shellStatus == ShellStatus.Running -> onShellDetails
                    shellStatus == ShellStatus.Stopped && launcherReady -> vm::startShell
                    else -> null
                },
            )
            OsDivider()
            OsRow(
                title = stringResource(R.string.keep_wireless_title),
                summary = stringResource(R.string.keep_wireless_hint),
                icon = Icons.Rounded.WifiProtectedSetup,
                trailing = { Switch(checked = settings.keepWirelessDebugging, onCheckedChange = vm::setKeepWirelessDebugging) },
                onClick = { vm.setKeepWirelessDebugging(!settings.keepWirelessDebugging) },
            )
            if (settings.keepWirelessDebugging) {
                OsDivider()
                OsRow(
                    title = stringResource(R.string.known_networks_title),
                    summary = if (settings.knownNetworks.isEmpty()) stringResource(R.string.known_networks_empty)
                    else stringResource(R.string.known_networks_list, settings.knownNetworks.sorted().joinToString(", ")),
                    icon = Icons.Rounded.Home,
                    trailing = { Switch(checked = settings.knownNetworksOnly, onCheckedChange = vm::setKnownNetworksOnly) },
                    onClick = { vm.setKnownNetworksOnly(!settings.knownNetworksOnly) },
                )
                if (settings.knownNetworks.isNotEmpty()) {
                    OsDivider()
                    OsRow(
                        title = stringResource(R.string.known_networks_forget),
                        icon = Icons.Rounded.DeleteSweep,
                        onClick = vm::clearKnownNetworks,
                    )
                }
            }
            OsDivider()
            if (BuildConfig.DEBUG) AdbCommandRow(vm.adbCommand)
        }

        OsGroup(stringResource(R.string.section_permissions)) {
            val inCall = settings.detectionMode == DetectionMode.InCall
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PermissionRow(Icons.Rounded.Notifications, stringResource(R.string.step_notifications), null, setup.notifications, !busy) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
                OsDivider()
            }
            if (inCall) {
                PermissionRow(
                    Icons.Rounded.PhoneInTalk,
                    stringResource(R.string.step_ongoing_calls),
                    stringResource(R.string.ongoing_calls_hint),
                    setup.ongoingCalls,
                    !busy && (shellStatus == ShellStatus.Running || launcherReady),
                    vm::grantOngoingCalls,
                )
            } else {
                PermissionRow(Icons.Rounded.Call, stringResource(R.string.step_phone_permissions), null, setup.phonePermissions, !busy) {
                    permissionLauncher.launch(SetupChecks.phonePermissions)
                }
            }
            OsDivider()
            PermissionRow(Icons.Rounded.Contacts, stringResource(R.string.step_contacts), stringResource(R.string.contacts_hint), setup.contacts, !busy) {
                permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
            }
            OsDivider()
            PermissionRow(Icons.Rounded.BatteryChargingFull, stringResource(R.string.step_battery), stringResource(R.string.battery_hint), setup.batteryUnrestricted, !busy) {
                @Suppress("BatteryLife")
                val intent = SetupChecks.batteryIntent(context.packageName)
                context.startActivity(intent)
            }
        }

        OsGroup(stringResource(R.string.section_storage)) {
            OsRow(
                title = stringResource(R.string.step_folder),
                summary = setup.customFolderName ?: stringResource(R.string.folder_default, RecordingFiles.DEFAULT_DIR),
                icon = Icons.Rounded.Folder,
                value = stringResource(R.string.action_choose),
                chevron = true,
                enabled = !busy,
            ) { folderLauncher.launch(settings.folder) }
            if (setup.customFolderName != null) {
                OsDivider()
                OsRow(
                    title = stringResource(R.string.action_default),
                    summary = RecordingFiles.DEFAULT_DIR,
                    icon = Icons.Rounded.Restore,
                    enabled = !busy,
                    onClick = vm::resetFolder,
                )
            }
        }

        OsGroup(stringResource(R.string.detection_title)) {
            DetectionRow(DetectionMode.InCall, R.string.detection_incall, R.string.detection_incall_hint, settings.detectionMode, vm)
            OsDivider()
            DetectionRow(DetectionMode.PhoneState, R.string.detection_phone_state, R.string.detection_phone_state_hint, settings.detectionMode, vm)
        }

        CaptureSettings(settings.capture, settings.detectionMode, vm)
    }
}

@Composable
private fun CaptureSettings(capture: CapturePrefs, detection: DetectionMode, vm: MainViewModel) {
    val messengersSupported = Build.VERSION.SDK_INT >= CapturePolicy.MESSENGER_MIN_SDK
    val needs14 = stringResource(R.string.capture_needs_14)
    OsGroup(stringResource(R.string.capture_title)) {
        ChoiceRow(stringResource(R.string.capture_engine_scrcpy), stringResource(R.string.capture_engine_scrcpy_hint), Icons.Rounded.GraphicEq, capture.engine == CaptureEngine.Scrcpy) {
            vm.setCaptureEngine(CaptureEngine.Scrcpy)
        }
        OsDivider()
        ChoiceRow(stringResource(R.string.capture_engine_direct), stringResource(R.string.capture_engine_direct_hint), Icons.Rounded.GraphicEq, capture.engine == CaptureEngine.Direct) {
            vm.setCaptureEngine(CaptureEngine.Direct)
        }
    }
    if (capture.engine == CaptureEngine.Direct) {
        OsGroup(stringResource(R.string.capture_source_title)) {
            ChoiceRow(stringResource(R.string.capture_source_voice_call), stringResource(R.string.capture_source_voice_call_hint), Icons.Rounded.Mic, capture.cellularSource == CellularSource.VoiceCall) {
                vm.setCellularSource(CellularSource.VoiceCall)
            }
            OsDivider()
            ChoiceRow(stringResource(R.string.capture_source_split), stringResource(R.string.capture_source_split_hint), Icons.Rounded.Mic, capture.cellularSource == CellularSource.Split) {
                vm.setCellularSource(CellularSource.Split)
            }
        }
    }
    OsGroup(stringResource(R.string.capture_wifi_title)) {
        ChoiceRow(stringResource(R.string.capture_wifi_as_call), null, Icons.Rounded.WifiCalling, capture.wifiCallingSource == WifiCallingSource.VoiceCall) {
            vm.setWifiCallingSource(WifiCallingSource.VoiceCall)
        }
        OsDivider()
        ChoiceRow(
            stringResource(R.string.capture_wifi_as_messenger),
            if (messengersSupported) stringResource(R.string.capture_wifi_as_messenger_hint) else needs14,
            Icons.Rounded.WifiCalling,
            capture.wifiCallingSource == WifiCallingSource.Messenger && messengersSupported,
            enabled = messengersSupported,
        ) { vm.setWifiCallingSource(WifiCallingSource.Messenger) }
    }
    OsGroup(stringResource(R.string.capture_messengers_title)) {
        val hint = when {
            !messengersSupported -> needs14
            detection == DetectionMode.PhoneState ->
                stringResource(R.string.capture_messengers_hint) + " " + stringResource(R.string.capture_messengers_phone_state)
            else -> stringResource(R.string.capture_messengers_hint)
        }
        val on = capture.recordMessengers && messengersSupported
        OsRow(
            title = stringResource(R.string.capture_messengers),
            summary = hint,
            icon = Icons.Rounded.Forum,
            enabled = messengersSupported,
            trailing = { Switch(checked = on, enabled = messengersSupported, onCheckedChange = vm::setRecordMessengers) },
            onClick = if (messengersSupported) ({ vm.setRecordMessengers(!capture.recordMessengers) }) else null,
        )
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    hint: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OsRow(
        title = title,
        summary = hint,
        icon = icon,
        enabled = enabled,
        trailing = { if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) },
        onClick = if (enabled) onClick else null,
    )
}

@Composable
private fun PermissionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    hint: String?,
    granted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OsRow(
        title = title,
        summary = if (granted) null else hint,
        icon = icon,
        value = stringResource(if (granted) R.string.value_allowed else R.string.action_allow),
        valueColor = if (granted) LocalStatusColors.current.onReady else MaterialTheme.colorScheme.primary,
        chevron = !granted,
        enabled = granted || enabled,
        onClick = if (granted) null else onClick,
    )
}

@Composable
private fun AdbCommandRow(command: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column {
        OsRow(
            title = stringResource(R.string.adb_command_title),
            summary = stringResource(R.string.adb_command_hint),
            icon = Icons.Rounded.Terminal,
            chevron = true,
            onClick = { open = !open },
        )
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                    SelectionContainer {
                        Text(
                            command,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(command)) }) {
                    Text(stringResource(R.string.action_copy_command))
                }
            }
        }
    }
}

@Composable
private fun DetectionRow(mode: DetectionMode, title: Int, hint: Int, selected: DetectionMode, vm: MainViewModel) {
    val supported = vm.detectionSupported(mode)
    OsRow(
        title = stringResource(title),
        summary = stringResource(hint),
        icon = if (mode == DetectionMode.InCall) Icons.Rounded.SettingsPhone else Icons.Rounded.Call,
        enabled = supported,
        trailing = {
            if (mode == selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
        },
        onClick = { vm.setDetectionMode(mode) },
    )
}
