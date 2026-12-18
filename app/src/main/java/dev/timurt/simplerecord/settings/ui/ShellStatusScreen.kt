package dev.timurt.simplerecord.settings.ui

import android.os.Debug
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellHealth
import dev.timurt.simplerecord.core.shell.ShellStatus
import dev.timurt.simplerecord.shell.ShellContract
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow
import dev.timurt.simplerecord.ui.components.SettingsPage
import dev.timurt.simplerecord.ui.theme.LocalStatusColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ShellStatusScreen(vm: MainViewModel, onBack: () -> Unit) {
    val status by vm.shellStatus.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    var health by remember { mutableStateOf<ShellHealth?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var restarting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(status) {
        while (true) {
            health = vm.shellHealth()
            now = System.currentTimeMillis()
            delay(REFRESH_MS)
        }
    }

    SettingsPage(stringResource(R.string.step_shell), onBack) {

        val h = health
        val ok = LocalStatusColors.current.onReady
        OsGroup(stringResource(R.string.shell_section_state)) {
            OsRow(
                title = stringResource(R.string.shell_state),
                value = stringResource(
                    when (status) {
                        ShellStatus.Running -> R.string.value_running
                        ShellStatus.Starting -> R.string.value_starting
                        ShellStatus.Stopped -> R.string.value_stopped
                    },
                ),
                valueColor = if (status == ShellStatus.Running) ok else MaterialTheme.colorScheme.error,
            )
            if (h != null) {
                OsDivider(16.dp)
                OsRow(stringResource(R.string.shell_uptime), value = uptime(now - h.startedAtMs))
                OsDivider(16.dp)
                OsRow(
                    stringResource(R.string.shell_memory),
                    summary = stringResource(R.string.shell_memory_pss, h.pssKb / 1024.0),
                    value = stringResource(R.string.shell_memory_value, h.privateKb / 1024.0),
                )
                OsDivider(16.dp)
                OsRow(stringResource(R.string.shell_threads), value = h.threads.toString())
                OsDivider(16.dp)
                OsRow(stringResource(R.string.shell_pid), value = "${h.pid}${SEP}uid ${h.uid}")
            }
        }

        if (h != null) {
            OsGroup(stringResource(R.string.shell_section_capture)) {
                OsRow(
                    stringResource(R.string.shell_capture_now),
                    value = stringResource(if (h.captureActive) R.string.shell_capture_active else R.string.shell_capture_idle),
                    valueColor = if (h.captureActive) ok else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OsDivider(16.dp)
                OsRow(stringResource(R.string.shell_captures), value = h.captures.toString())
                if (h.lastEndAtMs > 0) {
                    OsDivider(16.dp)
                    OsRow(
                        stringResource(R.string.shell_last_capture),
                        summary = ShellContract.endReasonName(h.lastEndReason),
                        value = clock(h.lastEndAtMs),
                    )
                }
            }

            OsGroup(stringResource(R.string.shell_section_guard)) {
                OsRow(
                    stringResource(R.string.keep_wireless_title),
                    value = stringResource(if (h.guardEnabled) R.string.value_on_short else R.string.value_off_short),
                )
                OsDivider(16.dp)
                OsRow(stringResource(R.string.shell_known_networks), value = h.guardKnownNetworks.toString())
                OsDivider(16.dp)
                OsRow(
                    stringResource(R.string.shell_guard_restores),
                    value = if (h.guardRestores == 0) "0" else "${h.guardRestores}$SEP${clock(h.guardLastRestoreAtMs)}",
                )
                if (h.guardNetworkUnknown) {
                    OsDivider(16.dp)
                    OsRow(stringResource(R.string.shell_guard_network_unknown), summary = stringResource(R.string.shell_guard_network_unknown_hint))
                }
            }
        }

        OsGroup(stringResource(R.string.shell_section_app)) {
            val appMemory = remember(now) { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024.0 }
            OsRow(stringResource(R.string.shell_app_memory), value = stringResource(R.string.shell_memory_value, appMemory))
        }

        CompatibilityGroup(vm, refreshKey = status)

        val paired by vm.adbPaired.collectAsStateWithLifecycle()
        val wirelessOn by vm.wirelessDebuggingOn.collectAsStateWithLifecycle()
        val canLaunch = paired && wirelessOn
        val canRestart = !restarting && recording is RecordingState.Idle && canLaunch
        OsGroup {
            OsRow(
                title = stringResource(if (restarting) R.string.shell_restarting else R.string.shell_restart),
                summary = stringResource(
                    when {
                        canRestart || restarting -> R.string.shell_restart_hint
                        !canLaunch -> R.string.shell_restart_no_launcher
                        else -> R.string.shell_restart_blocked
                    },
                ),
                icon = Icons.Rounded.RestartAlt,
                enabled = canRestart,
                onClick = {
                    restarting = true
                    scope.launch {
                        vm.restartShell()
                        restarting = false
                    }
                },
            )
        }
    }
}

@Composable
private fun CompatibilityGroup(vm: MainViewModel, refreshKey: Any) {
    val clipboard = LocalClipboardManager.current
    var report by remember { mutableStateOf<CompatibilityReport?>(null) }
    LaunchedEffect(refreshKey) { report = vm.compatibility() }
    val r = report ?: return
    OsGroup(stringResource(R.string.compat_section)) {
        OsRow(stringResource(R.string.compat_phone), value = "${r.manufacturer} ${r.model}")
        OsDivider(16.dp)
        OsRow(stringResource(R.string.compat_android), summary = r.display, value = "${r.release}${SEP}SDK ${r.sdk}")
        OsDivider(16.dp)
        OsRow(stringResource(R.string.compat_engine), value = r.capture.engine.name)
        r.plans().forEach { (route, plan) ->
            OsDivider(16.dp)
            OsRow(stringResource(R.string.compat_plan, route.name), value = plan)
        }
        OsDivider(16.dp)
        OsRow(
            stringResource(R.string.compat_calls_checked),
            summary = r.verdicts.takeLast(VERDICTS_SHOWN).asReversed().joinToString { "${clock(it.atMs)} ${it.verdict}" }.ifEmpty { null },
            value = r.verdicts.size.toString(),
        )
        OsDivider(16.dp)
        OsRow(stringResource(R.string.compat_ongoing_calls), value = stringResource(if (r.ongoingCalls) R.string.value_on_short else R.string.value_off_short))
        OsDivider(16.dp)
        OsRow(
            title = stringResource(R.string.compat_copy),
            summary = stringResource(R.string.compat_copy_hint),
            icon = Icons.Rounded.ContentCopy,
            onClick = {
                clipboard.setText(AnnotatedString(r.text()))
                log.d { "compatibility report copied" }
            },
        )
    }
}

private val log = Logger("ShellStatus")
private const val VERDICTS_SHOWN = 3

private fun clock(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

private fun uptime(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)

private const val REFRESH_MS = 2_000L
