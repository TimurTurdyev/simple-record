package dev.timurt.simplerecord.settings.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.ContactPhone
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow

private val THRESHOLDS = listOf(0, 15, 30, 60)
private val DIGEST_HOURS = listOf(7, 8, 9, 10, 11, 12)

@Composable
fun AfterCallSettings(vm: MainViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val seconds = settings.skipShortCallsSec
    OsGroup {
        OsRow(
            title = stringResource(R.string.after_call_card),
            summary = stringResource(R.string.after_call_card_hint),
            icon = Icons.Rounded.Notifications,
            trailing = { Switch(checked = settings.afterCallCard, onCheckedChange = vm::setAfterCallCard) },
            onClick = { vm.setAfterCallCard(!settings.afterCallCard) },
        )
        OsDivider()
        Box {
            OsRow(
                title = stringResource(R.string.short_calls_title),
                summary = stringResource(R.string.short_calls_hint),
                icon = Icons.Rounded.Timer,
                value = thresholdLabel(seconds),
                chevron = true,
            ) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                THRESHOLDS.forEach { s ->
                    DropdownMenuItem(text = { Text(thresholdLabel(s)) }, onClick = {
                        menu = false
                        vm.setSkipShortCalls(s)
                    })
                }
            }
        }
        OsDivider()
        OsRow(
            title = stringResource(R.string.short_calls_unknown_only),
            summary = stringResource(R.string.short_calls_unknown_only_hint),
            icon = Icons.Rounded.ContactPhone,
            enabled = seconds > 0,
            trailing = { Switch(checked = settings.skipShortUnknownOnly, onCheckedChange = vm::setSkipShortUnknownOnly, enabled = seconds > 0) },
            onClick = { vm.setSkipShortUnknownOnly(!settings.skipShortUnknownOnly) },
        )
    }
    OsGroup(stringResource(R.string.section_spam)) {
        OsRow(
            title = stringResource(R.string.hide_spam),
            summary = stringResource(R.string.hide_spam_hint),
            icon = Icons.Rounded.Block,
            trailing = { Switch(checked = settings.hideSpam, onCheckedChange = vm::setHideSpam) },
            onClick = { vm.setHideSpam(!settings.hideSpam) },
        )
        OsDivider()
        OsRow(
            title = stringResource(R.string.delete_spam),
            summary = stringResource(R.string.delete_spam_hint),
            icon = Icons.Rounded.AutoDelete,
            trailing = { Switch(checked = settings.deleteSpam, onCheckedChange = vm::setDeleteSpam) },
            onClick = { vm.setDeleteSpam(!settings.deleteSpam) },
        )
    }
    OsGroup(stringResource(R.string.section_tasks)) {
        OsRow(
            title = stringResource(R.string.task_digest),
            summary = stringResource(R.string.task_digest_hint),
            icon = Icons.Rounded.WbSunny,
            trailing = { Switch(checked = settings.taskDigest, onCheckedChange = vm::setTaskDigest) },
            onClick = { vm.setTaskDigest(!settings.taskDigest) },
        )
        OsDivider()
        var hours by remember { mutableStateOf(false) }
        Box {
            OsRow(
                title = stringResource(R.string.task_digest_hour),
                icon = Icons.Rounded.Schedule,
                value = stringResource(R.string.task_digest_time, settings.taskDigestHour),
                chevron = true,
                enabled = settings.taskDigest,
            ) { hours = true }
            DropdownMenu(expanded = hours, onDismissRequest = { hours = false }) {
                DIGEST_HOURS.forEach { h ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.task_digest_time, h)) }, onClick = { hours = false; vm.setTaskDigestHour(h) })
                }
            }
        }
    }
}

@Composable
private fun thresholdLabel(seconds: Int): String =
    if (seconds == 0) stringResource(R.string.short_calls_keep_all) else stringResource(R.string.short_calls_under, seconds)
