package dev.timurt.simplerecord

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import dev.timurt.simplerecord.recording.memo.DictaphoneScreen
import dev.timurt.simplerecord.recording.memo.DictaphoneViewModel
import android.os.Bundle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.settings.ui.ShellStatusScreen
import androidx.compose.foundation.layout.PaddingValues
import dev.timurt.simplerecord.library.ui.PersonScreen
import dev.timurt.simplerecord.library.ui.TopicScreen
import dev.timurt.simplerecord.tasks.ui.TriageScreen
import dev.timurt.simplerecord.stats.ui.StatsScreen
import dev.timurt.simplerecord.ui.TASK_SEEK_LEAD_MS
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.tasks.ui.NoteScreen
import androidx.compose.runtime.key
import java.util.UUID
import dev.timurt.simplerecord.ui.components.PageBar
import dev.timurt.simplerecord.library.ui.CallScreen
import dev.timurt.simplerecord.library.ui.MacRecordScreen
import dev.timurt.simplerecord.library.ui.TrashScreen
import dev.timurt.simplerecord.macsync.ui.MacSyncScreen
import dev.timurt.simplerecord.ui.AppShell
import dev.timurt.simplerecord.ui.Tab
import dev.timurt.simplerecord.ui.Readiness
import dev.timurt.simplerecord.onboarding.SetupWizard
import dev.timurt.simplerecord.ui.SettingsSection
import dev.timurt.simplerecord.ui.components.SettingsPage
import dev.timurt.simplerecord.transcription.ui.DictionaryScreen
import dev.timurt.simplerecord.settings.ui.RecordingSettingsContent
import dev.timurt.simplerecord.settings.ui.AfterCallSettings
import dev.timurt.simplerecord.settings.ui.ImportSettings
import dev.timurt.simplerecord.transcription.ui.TranscriptionSettings
import androidx.compose.ui.res.stringResource
import dev.timurt.simplerecord.ui.MainViewModel
import dev.timurt.simplerecord.ui.about.AboutScreen
import dev.timurt.simplerecord.ui.about.LogsScreen
import dev.timurt.simplerecord.ui.theme.SimpleRecordTheme

class MainActivity : ComponentActivity() {
    companion object {
        /** File name of the first part of a call to open. */
        const val EXTRA_OPEN_CALL = "open_call"
        const val EXTRA_OPEN_DICTAPHONE = "open_dictaphone"
        const val EXTRA_OPEN_TASKS = "open_tasks"
        /** The call whose suggestions to sort. */
        const val EXTRA_OPEN_TRIAGE = "open_triage"
        /** The task to open as a note. */
        const val EXTRA_OPEN_NOTE = "open_note"
        const val EXTRA_OPEN_SETUP = "open_setup"
    }

    private val openRequest = MutableStateFlow<String?>(null)

    private val openDictaphone = MutableStateFlow(false)

    private val openTasks = MutableStateFlow(false)

    private val openSetup = MutableStateFlow(false)

    private val openTriage = MutableStateFlow<String?>(null)

    private val openNoteRequest = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_CALL)?.let { openRequest.value = it }
        if (intent.getBooleanExtra(EXTRA_OPEN_DICTAPHONE, false)) openDictaphone.value = true
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) openTasks.value = true
        if (intent.getBooleanExtra(EXTRA_OPEN_SETUP, false)) openSetup.value = true
        intent.getStringExtra(EXTRA_OPEN_TRIAGE)?.let { openTriage.value = it }
        intent.getStringExtra(EXTRA_OPEN_NOTE)?.let { openNoteRequest.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            openRequest.value = intent?.getStringExtra(EXTRA_OPEN_CALL)
            openDictaphone.value = intent?.getBooleanExtra(EXTRA_OPEN_DICTAPHONE, false) == true
            openTasks.value = intent?.getBooleanExtra(EXTRA_OPEN_TASKS, false) == true
            openSetup.value = intent?.getBooleanExtra(EXTRA_OPEN_SETUP, false) == true
            openTriage.value = intent?.getStringExtra(EXTRA_OPEN_TRIAGE)
            openNoteRequest.value = intent?.getStringExtra(EXTRA_OPEN_NOTE)
        }
        val container = (application as App).container
        setContent {
            SimpleRecordTheme {
                Surface(Modifier.fillMaxSize()) {
                    var screen by rememberSaveable { mutableStateOf(Screen.Main) }
                    var transcriptCall by rememberSaveable { mutableStateOf<String?>(null) }
                    var macRecord by rememberSaveable { mutableStateOf<String?>(null) }
                    var person by rememberSaveable { mutableStateOf<String?>(null) }
                    var topicId by rememberSaveable { mutableStateOf<String?>(null) }
                    var noteId by rememberSaveable { mutableStateOf<String?>(null) }
                    var noteFresh by rememberSaveable { mutableStateOf(false) }
                    // Pages opened from pages: back returns to the one before, not to the tabs.
                    var trail by rememberSaveable { mutableStateOf(listOf<String>()) }
                    val here = { listOf(screen.name, transcriptCall.orEmpty(), macRecord.orEmpty(), person.orEmpty(), topicId.orEmpty(), noteId.orEmpty()).joinToString(TRAIL_SEP) }
                    val open = { to: Screen, set: () -> Unit ->
                        trail = if (screen == Screen.Main) emptyList() else trail + here()
                        set()
                        screen = to
                    }
                    val goBack = {
                        val prev = trail.lastOrNull()?.split(TRAIL_SEP)
                        trail = trail.dropLast(1)
                        if (prev == null || prev.size < 5) {
                            screen = Screen.Main
                        } else {
                            transcriptCall = prev[1].ifEmpty { null }
                            macRecord = prev[2].ifEmpty { null }
                            person = prev[3].ifEmpty { null }
                            topicId = prev[4].ifEmpty { null }
                            noteId = prev.getOrNull(5)?.ifEmpty { null }
                            // A note page met again was made when it was first opened.
                            noteFresh = false
                            screen = Screen.valueOf(prev[0])
                        }
                    }
                    val openTranscript = { key: String -> open(Screen.Transcript) { transcriptCall = key } }
                    val openMacRecord = { id: String -> open(Screen.MacRecord) { macRecord = id } }
                    val openPerson = { who: String -> open(Screen.Person) { person = who } }
                    val openTopic = { id: String -> open(Screen.Topic) { topicId = id } }
                    val openNote = { id: String ->
                        open(Screen.Note) {
                            noteId = id
                            noteFresh = false
                        }
                    }
                    val newNote = {
                        open(Screen.Note) {
                            noteId = Task.OWN + UUID.randomUUID()
                            noteFresh = true
                        }
                    }
                    var tab by rememberSaveable { mutableStateOf(Tab.Recordings) }
                    val vm = viewModel { MainViewModel(container) }
                    val library = viewModel { LibraryViewModel(container) }
                    val dictaphone = viewModel { DictaphoneViewModel(container) }
                    val context = LocalContext.current
                    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                        if (granted) {
                            dictaphone.start()
                        } else {
                            Toast.makeText(context, R.string.dictaphone_mic_denied, Toast.LENGTH_LONG).show()
                        }
                    }
                    // Opening the recorder never starts it: a stray tap must not record the room.
                    val startDictaphone = { screen = Screen.Dictaphone }
                    val startMemo: () -> Unit = {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            dictaphone.start()
                        } else {
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    val dictaphoneRequested by openDictaphone.collectAsStateWithLifecycle()
                    LaunchedEffect(dictaphoneRequested) {
                        if (dictaphoneRequested) {
                            openDictaphone.value = false
                            screen = Screen.Dictaphone
                        }
                    }
                    val setupRequested by openSetup.collectAsStateWithLifecycle()
                    LaunchedEffect(setupRequested) {
                        if (setupRequested) {
                            openSetup.value = false
                            screen = Screen.Setup
                        }
                    }
                    var triageKey by rememberSaveable { mutableStateOf<String?>(null) }
                    val tasksRequested by openTasks.collectAsStateWithLifecycle()
                    LaunchedEffect(tasksRequested) {
                        if (tasksRequested) {
                            openTasks.value = false
                            trail = emptyList()
                            tab = Tab.Tasks
                            screen = Screen.Main
                        }
                    }
                    val noteRequested by openNoteRequest.collectAsStateWithLifecycle()
                    LaunchedEffect(noteRequested) {
                        noteRequested?.let { id ->
                            openNoteRequest.value = null
                            trail = emptyList()
                            tab = Tab.Tasks
                            noteId = id
                            noteFresh = false
                            screen = Screen.Note
                        }
                    }
                    val triageRequested by openTriage.collectAsStateWithLifecycle()
                    LaunchedEffect(triageRequested) {
                        triageRequested?.let { key ->
                            openTriage.value = null
                            trail = emptyList()
                            tab = Tab.Tasks
                            triageKey = key
                            screen = Screen.Triage
                        }
                    }
                    // First run: walk through setup once, unless recording already works.
                    var setupChecked by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        if (setupChecked) return@LaunchedEffect
                        setupChecked = true
                        // Stored settings and the shell status arrive asynchronously; defaults would say "not ready".
                        delay(SETUP_CHECK_DELAY_MS)
                        if (vm.settings.value.setupSeen) return@LaunchedEffect
                        if (vm.readiness.value.readiness == Readiness.NotReady) screen = Screen.Setup else vm.finishSetup()
                    }
                    // A tap on the after-call card opens that call once the list knows it.
                    val calls by library.calls.collectAsStateWithLifecycle()
                    val pendingOpen by openRequest.collectAsStateWithLifecycle()
                    LaunchedEffect(calls, pendingOpen) {
                        val name = pendingOpen ?: return@LaunchedEffect
                        val call = library.callByName(name) ?: return@LaunchedEffect
                        openRequest.value = null
                        trail = emptyList()
                        transcriptCall = call.key
                        screen = Screen.Transcript
                    }
                    // Lists keep their scroll while a call or a settings page is open over them.
                    val mainState = rememberSaveableStateHolder()
                    when (screen) {
                        Screen.Main -> mainState.SaveableStateProvider("main") { AppShell(
                            vm, library,
                            tab = tab,
                            onTab = { tab = it },
                            onAbout = { screen = Screen.About },
                            onOpenSettings = { section ->
                                screen = when (section) {
                                    SettingsSection.Recording -> Screen.RecordingSettings
                                    SettingsSection.Transcription -> Screen.TranscriptionSettings
                                    SettingsSection.AfterCall -> Screen.AfterCallSettings
                                    SettingsSection.Imports -> Screen.ImportSettings
                                    SettingsSection.Setup -> Screen.Setup
                                }
                            },
                            onMacSync = { screen = Screen.MacSync },
                            onDictaphone = startDictaphone,
                            onOpenTranscript = openTranscript,
                            onOpenMacRecord = openMacRecord,
                            onOpenTrash = { screen = Screen.Trash },
                            onOpenPerson = openPerson,
                            onOpenTopic = openTopic,
                            onTriage = { open(Screen.Triage) { triageKey = null } },
                            onStats = { screen = Screen.Stats },
                            onOpenNote = openNote,
                            onNewNote = newNote,
                        ) }
                        Screen.Transcript -> Subpage(onBack = goBack) {
                            CallScreen(library, transcriptCall.orEmpty(), onBack = goBack, onOpenPerson = openPerson, onOpenTopic = openTopic, onOpenNote = openNote)
                        }
                        Screen.Person -> Subpage(onBack = goBack) {
                            PersonScreen(
                                library, person.orEmpty(), onBack = goBack, onOpenTopic = openTopic, onOpenTranscript = openTranscript, onOpenMacRecord = openMacRecord,
                                onOpenNote = openNote,
                                onNewNote = { who, numbers ->
                                    val id = Task.OWN + UUID.randomUUID()
                                    library.createNote(id, who, numbers)
                                    open(Screen.Note) {
                                        noteId = id
                                        noteFresh = true
                                    }
                                },
                            )
                        }
                        Screen.Topic -> Subpage(onBack = goBack) {
                            // A merge shows the topic merged into in place of the one gone.
                            TopicScreen(
                                library, topicId.orEmpty(), onBack = goBack, onOpenTopic = { topicId = it }, onOpenTranscript = openTranscript, onOpenMacRecord = openMacRecord,
                                onOpenNote = openNote,
                            )
                        }
                        Screen.Note -> Subpage(onBack = goBack) {
                            key(noteId) {
                                NoteScreen(
                                    library, noteId.orEmpty(), noteFresh, onBack = goBack,
                                    onOpenCall = { call, atMs ->
                                        // Word times lag a little behind the word itself.
                                        atMs?.let { library.cue(call, (it - TASK_SEEK_LEAD_MS).coerceAtLeast(0)) }
                                        openTranscript(call.key)
                                    },
                                    onOpenMacRecord = openMacRecord, onOpenPerson = openPerson, onOpenTopic = openTopic,
                                )
                            }
                        }
                        Screen.Triage -> Subpage(onBack = goBack) {
                            TriageScreen(
                                library, onBack = goBack, onOpenMacRecord = openMacRecord, onlyKey = triageKey,
                                onOpenCall = { call, atMs ->
                                    atMs?.let { library.cue(call, (it - TASK_SEEK_LEAD_MS).coerceAtLeast(0)) }
                                    openTranscript(call.key)
                                },
                            )
                        }
                        Screen.Stats -> Subpage(onBack = { screen = Screen.Main }) {
                            StatsScreen(library, title = { PageBar(stringResource(R.string.tab_stats), onBack = { screen = Screen.Main }) }, contentPadding = PaddingValues())
                        }
                        Screen.Trash -> Subpage(onBack = { screen = Screen.Main }) {
                            TrashScreen(library, onBack = { screen = Screen.Main })
                        }
                        Screen.MacRecord -> Subpage(onBack = goBack) {
                            MacRecordScreen(library, macRecord.orEmpty(), onBack = goBack, onOpenTopic = openTopic)
                        }
                        Screen.Dictaphone -> Subpage(onBack = { screen = Screen.Main }) {
                            DictaphoneScreen(
                                dictaphone,
                                onStart = startMemo,
                                onBack = { screen = Screen.Main },
                                onSaved = { key ->
                                    library.reload()
                                    openRequest.value = key
                                    screen = Screen.Main
                                },
                            )
                        }
                        Screen.MacSync -> Subpage(onBack = { screen = Screen.Main }) {
                            MacSyncScreen(vm, onBack = { screen = Screen.Main })
                        }
                        Screen.Setup -> {
                            val finish = {
                                vm.finishSetup()
                                screen = Screen.Main
                            }
                            Subpage(onBack = finish) { SetupWizard(vm, onFinish = finish) }
                        }
                        Screen.RecordingSettings -> Subpage(onBack = { screen = Screen.Main }) {
                            SettingsPage(stringResource(R.string.settings_recording), onBack = { screen = Screen.Main }) {
                                RecordingSettingsContent(vm, onShellDetails = { screen = Screen.Shell })
                            }
                        }
                        Screen.TranscriptionSettings -> Subpage(onBack = { screen = Screen.Main }) {
                            SettingsPage(stringResource(R.string.section_transcription), onBack = { screen = Screen.Main }) {
                                TranscriptionSettings(vm, onDictionary = { screen = Screen.Dictionary })
                            }
                        }
                        Screen.Dictionary -> Subpage(onBack = { screen = Screen.TranscriptionSettings }) {
                            SettingsPage(stringResource(R.string.dictionary_title), onBack = { screen = Screen.TranscriptionSettings }) { DictionaryScreen(vm) }
                        }
                        Screen.AfterCallSettings -> Subpage(onBack = { screen = Screen.Main }) {
                            SettingsPage(stringResource(R.string.section_after_call), onBack = { screen = Screen.Main }) { AfterCallSettings(vm) }
                        }
                        Screen.ImportSettings -> Subpage(onBack = { screen = Screen.Main }) {
                            SettingsPage(stringResource(R.string.imports_title), onBack = { screen = Screen.Main }) { ImportSettings(vm) }
                        }
                        Screen.Shell -> Subpage(onBack = { screen = Screen.RecordingSettings }) {
                            ShellStatusScreen(vm, onBack = { screen = Screen.RecordingSettings })
                        }
                        Screen.About -> Subpage(onBack = { screen = Screen.Main }) {
                            AboutScreen(
                                onBack = { screen = Screen.Main },
                                onShowLogs = { screen = Screen.Logs },
                                onExportLogs = vm::exportLogs,
                            )
                        }
                        Screen.Logs -> Subpage(onBack = { screen = Screen.About }) {
                            LogsScreen(loadLines = vm::recentLogLines, onBack = { screen = Screen.About })
                        }
                    }
                }
            }
        }
    }
}

private const val SETUP_CHECK_DELAY_MS = 1_500L

private enum class Screen {
    Setup, Main, Dictaphone, About, Logs, Shell, Transcript, MacRecord, Person, Topic, Note, Triage, Stats, Trash, MacSync,
    RecordingSettings, TranscriptionSettings, Dictionary, AfterCallSettings, ImportSettings,
}

private const val TRAIL_SEP = "\t"

/** A full-screen page over the tabs: back goes to [onBack], content stays clear of system bars. */
@Composable
private fun Subpage(onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Box(Modifier.safeDrawingPadding()) { content() }
}
