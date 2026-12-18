package dev.timurt.simplerecord.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.shell.ShellStatus
import dev.timurt.simplerecord.detection.DetectionMode
import dev.timurt.simplerecord.ui.MainViewModel

private enum class Step(val icon: ImageVector, val title: Int, val text: Int, val action: Int, val optional: Boolean = false) {
    Notifications(Icons.Rounded.Notifications, R.string.wizard_notifications, R.string.wizard_notifications_text, R.string.action_allow),
    Pairing(Icons.Rounded.Wifi, R.string.wizard_pairing, R.string.wizard_pairing_text, R.string.wizard_pairing_action),
    Shell(Icons.Rounded.Memory, R.string.wizard_shell, R.string.wizard_shell_text, R.string.action_start),
    OngoingCalls(Icons.Rounded.PhoneInTalk, R.string.wizard_calls, R.string.wizard_calls_text, R.string.action_allow),
    Battery(Icons.Rounded.BatteryChargingFull, R.string.wizard_battery, R.string.wizard_battery_text, R.string.action_allow),
    Autostart(Icons.Rounded.RocketLaunch, R.string.wizard_autostart, R.string.wizard_autostart_text, R.string.action_open),
    Contacts(Icons.Rounded.Contacts, R.string.wizard_contacts, R.string.wizard_contacts_text, R.string.action_allow, optional = true),
}

/** First-run setup, one step at a time; the current step is the first one not done yet. */
@Composable
fun SetupWizard(vm: MainViewModel, onFinish: () -> Unit) {
    val context = LocalContext.current
    val setup by vm.setup.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val shell by vm.shellStatus.collectAsStateWithLifecycle()
    val paired by vm.adbPaired.collectAsStateWithLifecycle()
    val wirelessOn by vm.wirelessDebuggingOn.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var skipped by rememberSaveable { mutableStateOf(setOf<String>()) }
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refresh() }

    val oem = remember { OemGuide.current() }
    val steps = Step.entries.filter {
        when (it) {
            Step.Notifications -> Build.VERSION.SDK_INT >= 33
            Step.Autostart -> OemGuide.hasAutostart(oem)
            else -> true
        }
    }
    fun done(step: Step): Boolean = when (step) {
        Step.Notifications -> setup.notifications
        Step.Pairing -> paired && wirelessOn
        Step.Shell -> shell == ShellStatus.Running
        Step.OngoingCalls -> if (settings.detectionMode == DetectionMode.InCall) setup.ongoingCalls else setup.phonePermissions
        Step.Battery -> setup.batteryUnrestricted
        Step.Contacts -> setup.contacts
        Step.Autostart -> settings.autostartChecked
    }
    val current = steps.firstOrNull { !done(it) && it.name !in skipped }
    val doneCount = steps.count(::done)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(stringResource(R.string.wizard_title), style = MaterialTheme.typography.headlineMedium)
        LinearProgressIndicator(progress = { doneCount.toFloat() / steps.size }, modifier = Modifier.fillMaxWidth())
        steps.forEach { step -> StepRow(step, done(step), step == current) }
        Spacer(Modifier.height(4.dp))
        if (current == null) {
            Text(stringResource(R.string.wizard_done), style = MaterialTheme.typography.titleMedium)
            Button(onClick = onFinish, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wizard_finish)) }
            return@Column
        }
        Text(stringResource(current.text), style = MaterialTheme.typography.bodyLarge)
        val hint = when (current) {
            Step.Pairing -> if (Build.VERSION.SDK_INT >= SetupChecks.ANDROID_17) R.string.pairing_android17_hint else OemGuide.pairingHint(oem)
            Step.OngoingCalls -> OemGuide.callsHint(oem)
            Step.Autostart -> OemGuide.autostartHint(oem)
            else -> null
        }
        hint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val waiting = busy || (current == Step.Shell && shell == ShellStatus.Starting)
        Button(
            enabled = !waiting && (current != Step.Shell || (paired && wirelessOn)) && (current != Step.OngoingCalls || shell == ShellStatus.Running),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                when (current) {
                    Step.Notifications -> permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    Step.Pairing -> {
                        if (!paired) vm.startPairing()
                        SetupChecks.openWirelessDebugging(context)
                    }
                    Step.Shell -> vm.startShell()
                    Step.OngoingCalls ->
                        if (settings.detectionMode == DetectionMode.InCall) vm.grantOngoingCalls() else permissions.launch(SetupChecks.phonePermissions)
                    Step.Battery -> runCatching { context.startActivity(SetupChecks.batteryIntent(context.packageName)) }
                    Step.Contacts -> permissions.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                    Step.Autostart -> OemGuide.openFirst(context, OemGuide.autostartIntents(oem, context.packageName), "autostart")
                }
            },
        ) {
            if (waiting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(current.action))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (current == Step.Autostart) {
                TextButton(onClick = vm::setAutostartChecked) { Text(stringResource(R.string.wizard_autostart_done)) }
            } else if (current.optional) {
                TextButton(onClick = { skipped = skipped + current.name }) { Text(stringResource(R.string.wizard_skip)) }
            } else {
                Spacer(Modifier)
            }
            TextButton(onClick = onFinish) { Text(stringResource(R.string.wizard_later)) }
        }
    }
}

@Composable
private fun StepRow(step: Step, done: Boolean, current: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).background(
                if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                CircleShape,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (done) Icons.Rounded.CheckCircle else step.icon,
                null,
                tint = when {
                    done -> MaterialTheme.colorScheme.primary
                    current -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            stringResource(step.title) + if (step.optional) " " + stringResource(R.string.wizard_optional_suffix) else "",
            style = if (current) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            color = if (done || current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}
