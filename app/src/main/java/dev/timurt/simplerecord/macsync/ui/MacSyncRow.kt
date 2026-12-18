package dev.timurt.simplerecord.macsync.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow

@Composable
fun MacSyncRow(vm: MainViewModel, onOpen: () -> Unit) {
    val link by vm.macLink.collectAsStateWithLifecycle()
    OsGroup {
        // The Mac's name goes under the title: beside it the title wraps.
        val l = link
        OsRow(
            title = stringResource(R.string.mac_title),
            summary = when {
                l == null -> stringResource(R.string.mac_row_hint)
                l.revoked -> stringResource(R.string.mac_needs_pairing)
                !l.enabled -> l.macName + SEP + stringResource(R.string.value_off)
                else -> l.macName
            },
            icon = Icons.Rounded.Computer,
            chevron = true,
            onClick = onOpen,
        )
    }
}
