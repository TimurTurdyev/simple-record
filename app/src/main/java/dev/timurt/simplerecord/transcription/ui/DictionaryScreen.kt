package dev.timurt.simplerecord.transcription.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.transcription.Transcriptions.ModelState
import dev.timurt.simplerecord.transcription.data.DictionaryWord
import dev.timurt.simplerecord.transcription.engine.Hotwords
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.components.OsDivider
import dev.timurt.simplerecord.ui.components.OsGroup
import dev.timurt.simplerecord.ui.components.OsRow

/** The user's words: what the transcription listens for besides the caller's name. */
@Composable
fun ColumnScope.DictionaryScreen(vm: MainViewModel) {
    val words by vm.dictionary.collectAsStateWithLifecycle()
    val plain by vm.plainState.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.loadDictionary() }
    val add = {
        if (input.isNotBlank()) vm.addWords(input)
        input = ""
    }

    Text(
        stringResource(R.string.dictionary_hint) + if (plain != ModelState.Installed) "\n\n" + stringResource(R.string.dictionary_needs_plain) + "." else "",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.dictionary_add_hint)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.weight(1f),
        )
        Button(onClick = add, enabled = input.isNotBlank()) { Text(stringResource(R.string.action_add)) }
    }
    if (words.isEmpty()) {
        Text(stringResource(R.string.dictionary_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        OsGroup {
            words.forEachIndexed { i, w ->
                if (i > 0) OsDivider()
                val kind = stringResource(if (w.kind == DictionaryWord.Kind.Name) R.string.dictionary_kind_name else R.string.dictionary_kind_term)
                val fromMac = w.source != DictionaryWord.Source.Manual && w.source != DictionaryWord.Source.Edit
                OsRow(
                    title = w.word,
                    summary = when {
                        !Hotwords.spellable(w.stem) -> stringResource(R.string.dictionary_not_spellable)
                        fromMac -> "$kind, ${stringResource(R.string.dictionary_from_mac)}"
                        else -> kind
                    },
                    icon = if (w.kind == DictionaryWord.Kind.Name) Icons.Rounded.Person else Icons.Rounded.Spellcheck,
                    trailing = {
                        IconButton(onClick = { vm.removeWord(w.key) }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_delete)) }
                    },
                )
            }
        }
    }
}
