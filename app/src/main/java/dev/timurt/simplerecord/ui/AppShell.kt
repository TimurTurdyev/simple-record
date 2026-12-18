package dev.timurt.simplerecord.ui

import dev.timurt.simplerecord.ui.formatDuration
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import dev.timurt.simplerecord.recording.session.RecordingState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import dev.timurt.simplerecord.macsync.ui.macProgressText
import dev.timurt.simplerecord.macsync.MacSync
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.ui.Alignment
import dev.timurt.simplerecord.recording.memo.RECORD_RED
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.library.ui.RecordingsList
import dev.timurt.simplerecord.settings.ui.SettingsScreen
import dev.timurt.simplerecord.library.ui.PeopleTab
import dev.timurt.simplerecord.library.ui.TopicsTab
import dev.timurt.simplerecord.tasks.ui.TasksScreen

enum class SettingsSection { Recording, Transcription, AfterCall, Imports, Setup }

enum class Tab(val title: Int) {
    Recordings(R.string.app_name), People(R.string.tab_people), Topics(R.string.tab_topics), Tasks(R.string.tab_tasks), Settings(R.string.tab_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [tab] lives with the caller: subpages replace this screen, and coming back must land on the same tab. */
fun AppShell(
    vm: MainViewModel,
    library: LibraryViewModel,
    tab: Tab,
    onTab: (Tab) -> Unit,
    onAbout: () -> Unit,
    onOpenSettings: (SettingsSection) -> Unit,
    onMacSync: () -> Unit,
    onDictaphone: () -> Unit,
    onOpenTranscript: (String) -> Unit,
    onOpenMacRecord: (String) -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenPerson: (String) -> Unit = {},
    onOpenTopic: (String) -> Unit = {},
    onTriage: () -> Unit = {},
    onStats: () -> Unit = {},
    onOpenNote: (String) -> Unit = {},
    onNewNote: () -> Unit = {},
) {
    val topRecording by vm.recording.collectAsStateWithLifecycle()
    val topReadiness by vm.readiness.collectAsStateWithLifecycle()
    val tabTitle: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(tab.title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            // Readiness is about calls, so only the recordings tab wears it; the recorder sits next to it.
            if (tab == Tab.Recordings) {
                if (topRecording is RecordingState.Idle && topReadiness.readiness != Readiness.NotReady) {
                    ReadyBadge(topReadiness.readiness, onClick = { onOpenSettings(SettingsSection.Recording) })
                }
                IconButton(onClick = onDictaphone, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(Icons.Rounded.Mic, stringResource(R.string.dictaphone_start), tint = RECORD_RED)
                }
            }
        }
    }
    val memoState by vm.memoState.collectAsStateWithLifecycle()
    val memoMs by vm.memoMs.collectAsStateWithLifecycle()
    val memoPaused by vm.memoPaused.collectAsStateWithLifecycle()
    val memoActive = memoState !is RecordingState.Idle
    Scaffold(
        topBar = {
            Column {
            // Leaving the recorder must not hide that it still records: a bar on every tab leads back to it.
            if (memoActive) MemoBar(memoMs, memoPaused, onClick = onDictaphone)
            // Recordings and stats draw the title inside their lists, so it can scroll away.
            if (tab == Tab.Settings) TopAppBar(
                title = { Text(stringResource(tab.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                windowInsets = if (memoActive) WindowInsets(0) else TopAppBarDefaults.windowInsets,
            )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                val itemColors = NavigationBarItemDefaults.colors(
                    indicatorColor = Color.Transparent,
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NavigationBarItem(
                    selected = tab == Tab.Recordings,
                    onClick = { onTab(Tab.Recordings) },
                    icon = { Icon(Icons.Rounded.LibraryMusic, null) },
                    label = { Text(stringResource(R.string.tab_recordings)) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = tab == Tab.People,
                    onClick = { onTab(Tab.People) },
                    icon = { Icon(Icons.Rounded.People, null) },
                    label = { Text(stringResource(R.string.tab_people)) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = tab == Tab.Topics,
                    onClick = { onTab(Tab.Topics) },
                    icon = { Icon(Icons.Rounded.Label, null) },
                    label = { Text(stringResource(R.string.tab_topics)) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = tab == Tab.Tasks,
                    onClick = { onTab(Tab.Tasks) },
                    icon = { Icon(Icons.Rounded.TaskAlt, null) },
                    label = { Text(stringResource(R.string.tab_tasks)) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = tab == Tab.Settings,
                    onClick = { onTab(Tab.Settings) },
                    icon = { Icon(Icons.Rounded.Settings, null) },
                    label = { Text(stringResource(R.string.tab_settings)) },
                    colors = itemColors,
                )
            }
        },
    ) { padding ->
        when (tab) {
            Tab.Recordings -> {
                val recording by vm.recording.collectAsStateWithLifecycle()
                val readiness by vm.readiness.collectAsStateWithLifecycle()
                RecordingsList(
                    vm = library,
                    contentPadding = padding,
                    onOpenTranscript = onOpenTranscript,
                    onOpenMacRecord = onOpenMacRecord,
                    onOpenTrash = onOpenTrash,
                    hintsAllowed = recording is RecordingState.Idle && readiness.readiness != Readiness.NotReady,
                    title = tabTitle,
                    header = {
                        val callMarks by vm.callMarks.collectAsStateWithLifecycle()
                        var noteAt by remember { mutableStateOf<Long?>(null) }
                        StatusCard(
                            state = recording,
                            readiness = readiness.readiness,
                            notReadyReason = readiness.reason?.let { stringResource(it) },
                            describeFailure = vm::describe,
                            onFix = { onOpenSettings(SettingsSection.Setup) },
                            marks = callMarks.size,
                            onMark = vm::markCall,
                            onCaption = { noteAt = it },
                        )
                        noteAt?.let { at ->
                            NoteSheet(at, onText = vm::setCallNote, onNextMark = vm::markCall, onDelete = vm::removeCallMark, onDismiss = { noteAt = null })
                        }
                        val macProgress by vm.macProgress.collectAsStateWithLifecycle()
                        // Only an active pass: "waiting for Wi-Fi" after every call away from home would be noise here.
                        if (macProgress !is MacSync.Progress.Idle && macProgress !is MacSync.Progress.WaitingForWifi) {
                            macProgressText(macProgress)?.let { text ->
                                Row(
                                    Modifier.fillMaxWidth().clickable(onClick = onMacSync).padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                    Text(
                                        text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                        }
                    },
                )
            }
            Tab.People -> PeopleTab(library, title = tabTitle, contentPadding = padding, onOpenPerson = onOpenPerson)
            Tab.Topics -> TopicsTab(library, title = tabTitle, contentPadding = padding, onOpenTopic = onOpenTopic)
            Tab.Tasks -> TasksScreen(library, title = tabTitle, contentPadding = padding, onTriage = onTriage, onOpenNote = onOpenNote, onNewNote = onNewNote)
            Tab.Settings -> SettingsScreen(
                vm,
                contentPadding = padding,
                onRecording = { onOpenSettings(SettingsSection.Recording) },
                onTranscription = { onOpenSettings(SettingsSection.Transcription) },
                onAfterCall = { onOpenSettings(SettingsSection.AfterCall) },
                onImports = { onOpenSettings(SettingsSection.Imports) },
                onMacSync = onMacSync,
                onStats = onStats,
                onAbout = onAbout,
            )
        }
    }
}

@Composable
private fun MemoBar(ms: Long, paused: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(RECORD_RED).clickable(onClick = onClick).statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(Color.White, CircleShape))
        Text(
            stringResource(if (paused) R.string.memo_bar_paused else R.string.memo_bar_recording, formatDuration(ms)),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 10.dp).weight(1f),
        )
        Text(stringResource(R.string.memo_bar_back), color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/** Word times lag a little behind the word itself; a jump to a task starts this much earlier. */
internal const val TASK_SEEK_LEAD_MS = 300L
