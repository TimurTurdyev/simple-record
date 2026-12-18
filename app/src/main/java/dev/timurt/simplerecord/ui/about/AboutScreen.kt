package dev.timurt.simplerecord.ui.about

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger

private val log = Logger("About")

@Composable
fun AboutScreen(onBack: () -> Unit, onShowLogs: () -> Unit, onExportLogs: (Uri) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) onExportLogs(uri)
    }
    fun open(url: String) {
        uriHandler.openLink(url)
    }
    val shareText = stringResource(R.string.share_app_text, SHARE_URL)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.about_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME))

        DesktopCard(onOpen = { open(DESKTOP_URL) })
        TextButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText)
            context.startActivity(Intent.createChooser(send, null))
        }) {
            Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
            Text(stringResource(R.string.action_send_to_colleague), Modifier.padding(start = 8.dp))
        }

        Text(stringResource(R.string.about_license_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_license_text))
        Text(stringResource(R.string.about_license_terms), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { open(SOURCE_URL) }) { Text(stringResource(R.string.about_source_action)) }

        Text(stringResource(R.string.about_third_party_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_scrcpy))
        TextButton(onClick = { open(SCRCPY_URL) }) { Text(SCRCPY_URL) }
        Text(stringResource(R.string.about_libadb))
        TextButton(onClick = { open(LIBADB_URL) }) { Text(LIBADB_URL) }
        Text(stringResource(R.string.about_spake2))
        TextButton(onClick = { open(SPAKE2_URL) }) { Text(SPAKE2_URL) }
        Text(stringResource(R.string.about_conscrypt))
        TextButton(onClick = { open(CONSCRYPT_URL) }) { Text(CONSCRYPT_URL) }
        Text(stringResource(R.string.about_sherpa))
        TextButton(onClick = { open(SHERPA_URL) }) { Text(SHERPA_URL) }
        Text(stringResource(R.string.about_gigaam))
        TextButton(onClick = { open(GIGAAM_URL) }) { Text(GIGAAM_URL) }
        Text(stringResource(R.string.about_notice), style = MaterialTheme.typography.bodyMedium)

        Text(stringResource(R.string.about_support_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_support_text))
        TextButton(onClick = { open(SUPPORT_URL) }) { Text(stringResource(R.string.about_support_action)) }

        Text(stringResource(R.string.about_logs_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_logs_text))
        TextButton(onClick = onShowLogs) { Text(stringResource(R.string.action_show_logs)) }
        TextButton(onClick = { exportLauncher.launch("simple-record-log.txt") }) { Text(stringResource(R.string.action_export_logs)) }

        TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
    }
}

@Composable
private fun DesktopCard(onOpen: () -> Unit) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Laptop, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.about_desktop_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.about_desktop_text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOpen) { Text(stringResource(R.string.action_take_a_look)) }
            }
        }
    }
}

/** Opens [url] in the browser; false when nothing on the phone can. */
internal fun UriHandler.openLink(url: String): Boolean =
    runCatching { openUri(url) }.onFailure { log.e(it) { "cannot open $url" } }.isSuccess

// The site counts visits from the app by the from= tag in its log.
internal const val DESKTOP_URL = "https://simple-talk.ru/?from=record"
internal const val DESKTOP_URL_FROM_SYNC = "https://simple-talk.ru/?from=sync"
private const val SHARE_URL = "https://simple-talk.ru/record?from=share"
private const val SUPPORT_URL = "https://simple-talk.ru/record#support"
private const val SOURCE_URL = "https://github.com/TimurTurdyev/simple-record"
private const val SCRCPY_URL = "https://github.com/Genymobile/scrcpy"
private const val LIBADB_URL = "https://github.com/MuntashirAkon/libadb-android"
private const val SPAKE2_URL = "https://github.com/MuntashirAkon/spake2-java"
private const val CONSCRYPT_URL = "https://github.com/google/conscrypt"
private const val SHERPA_URL = "https://github.com/k2-fsa/sherpa-onnx"
private const val GIGAAM_URL = "https://github.com/salute-developers/GigaAM"
