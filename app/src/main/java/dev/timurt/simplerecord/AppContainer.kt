package dev.timurt.simplerecord

import dev.timurt.simplerecord.recording.marks.CallMarks
import android.content.Context
import android.net.Uri
import android.os.Build
import dev.timurt.simplerecord.core.adb.WirelessAdb
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.shell.ShellConnection
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.detection.CallEvents
import dev.timurt.simplerecord.detection.DetectionComponents
import dev.timurt.simplerecord.detection.DetectionHealth
import dev.timurt.simplerecord.onboarding.SetupChecks
import dev.timurt.simplerecord.detection.OngoingCallsAccess
import dev.timurt.simplerecord.detection.phonestate.PhoneStateTracker
import dev.timurt.simplerecord.detection.voip.AppNames
import dev.timurt.simplerecord.detection.voip.VoipCallSource
import dev.timurt.simplerecord.library.notify.CallCard
import dev.timurt.simplerecord.library.data.CallDeleter
import dev.timurt.simplerecord.library.data.M4aExport
import dev.timurt.simplerecord.recording.memo.Dictaphone
import dev.timurt.simplerecord.aftercall.AfterCall
import dev.timurt.simplerecord.library.data.ContactsLookup
import dev.timurt.simplerecord.library.data.RecordingsRepository
import dev.timurt.simplerecord.library.imports.CallLogSource
import dev.timurt.simplerecord.library.imports.ImportRegistry
import dev.timurt.simplerecord.library.imports.RecordingImporter
import dev.timurt.simplerecord.recording.RecordingCoordinator
import dev.timurt.simplerecord.recording.monitor.CaptureVerdicts
import dev.timurt.simplerecord.recording.monitor.SilenceMonitor
import dev.timurt.simplerecord.recording.capture.CaptureRouter
import dev.timurt.simplerecord.recording.capture.ScrcpyAudioCapture
import dev.timurt.simplerecord.recording.capture.direct.DirectAudioCapture
import dev.timurt.simplerecord.recording.capture.ServerJarInstaller
import dev.timurt.simplerecord.recording.output.RecoveryScanner
import dev.timurt.simplerecord.recording.output.SafRecordingOutputs
import dev.timurt.simplerecord.recording.output.SessionJournal
import dev.timurt.simplerecord.recording.service.RecordingNotifications
import dev.timurt.simplerecord.recording.session.RecordingSession
import dev.timurt.simplerecord.settings.data.Settings
import dev.timurt.simplerecord.settings.data.SettingsRepository
import dev.timurt.simplerecord.recording.policy.CaptureDecider
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.live.LiveTranscription
import dev.timurt.simplerecord.macsync.MacRecords
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.tasks.TaskDigest
import dev.timurt.simplerecord.tasks.NoteDictation
import dev.timurt.simplerecord.tasks.TaskBook
import dev.timurt.simplerecord.topics.TopicBook
import dev.timurt.simplerecord.companion.CallCompanion
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.io.File

class AppContainer(val context: Context) {
    val dispatchers = AppDispatchers()
    val appScope = CoroutineScope(SupervisorJob() + dispatchers.default)
    val mainScope = MainScope()

    val settings = SettingsRepository(context)
    val wirelessAdb = WirelessAdb(context)
    val shell = ShellConnection(context, wirelessAdb, settings, dispatchers, appScope)
    val notifications = RecordingNotifications(context)

    private val files = RecordingFiles(context)
    private val journal = SessionJournal(File(context.filesDir, "sessions"))
    val recovery = RecoveryScanner(journal, files)

    private val settingsNow = settings.settings.stateIn<Settings?>(appScope, SharingStarted.Eagerly, null)

    private val captureDecider = CaptureDecider({ settingsNow.value?.capture }, Build.VERSION.SDK_INT)
    val callEvents = CallEvents { call -> captureDecider.tracks(call.route) }

    val captureVerdicts = CaptureVerdicts(File(context.filesDir, "capture-verdicts.json"), appScope, dispatchers.io)
    val silence = SilenceMonitor(callEvents.muted, captureVerdicts)

    val session: RecordingSession = RecordingSession(
        capture = CaptureRouter(
            scrcpy = ScrcpyAudioCapture(shell, ServerJarInstaller(context, dispatchers), dispatchers),
            direct = DirectAudioCapture(shell, dispatchers),
        ),
        outputs = SafRecordingOutputs(files, journal) { settings.current().folder },
        dispatchers = dispatchers,
        scope = appScope,
        observer = silence,
        onCallFinished = { call, kept, callMs -> afterCall.onCallFinished(call, kept, callMs) },
    )

    val phoneStateTracker = PhoneStateTracker(callEvents.tracker, mainScope)
    val voipCalls = VoipCallSource(shell.voipCalls, callEvents.tracker, mainScope)
    val detectionComponents = DetectionComponents(context)
    val ongoingCalls = OngoingCallsAccess(context, shell, dispatchers)
    val detectionHealth = DetectionHealth(
        ongoingCalls, detectionComponents,
        phonePermissions = { SetupChecks.phonePermissionsGranted(context) },
        mode = { settings.current().takeIf { it.setupSeen }?.detectionMode },
        setMode = settings::setDetectionMode,
        notify = { outcome ->
            when (outcome) {
                DetectionHealth.Outcome.FellBack -> notifications.showDetectionFallback()
                DetectionHealth.Outcome.NeedsSetup -> notifications.showDetectionNeedsSetup()
            }
        },
    )

    val coordinator = RecordingCoordinator(
        context, callEvents, session, mainScope, notifications, captureDecider,
        firstMessengerNotice = settings::takeMessengerNotice,
    )

    val recordings = RecordingsRepository(context, settings, dispatchers)
    val contacts = ContactsLookup(context, dispatchers)
    val transcriptions = Transcriptions(context, dispatchers)
    val callCard = CallCard(context)
    val taskBook = TaskBook(context, transcriptions, contacts)
    val taskDigest = TaskDigest(context, settings, taskBook)
    val topicBook = TopicBook(context, transcriptions)
    val callDeleter: CallDeleter = CallDeleter(recordings, transcriptions) { macSync.syncSoon() }
    val macSync = MacSync(
        context, recordings, dispatchers,
        // A voice note's file grows like a call's; the Mac would get it cut short and without its note.
        recordingActive = { session.state.value !is RecordingState.Idle || dictaphone.session.state.value !is RecordingState.Idle },
        describe = { calls ->
            val names = contacts.names(calls.mapNotNull { it.info?.number }.toSet())
            val labels = transcriptions.labels()
            calls.associate { call ->
                val key = call.transcriptKey
                key to MacSync.CallMeta(
                    call.info?.number?.let(names::get) ?: labels[key]?.peer, labels[key]?.title, transcriptions.marks(key, withDeleted = true), labels[key]?.parties,
                    // The Mac ties a voice only to the user's own note; one dictated into a conversation's task is a record there.
                    task = taskBook.voices.value[key]?.takeIf { it.startsWith(Task.OWN) },
                )
            }
        },
        words = transcriptions::dictionaryJson,
        onWords = transcriptions::mergeDictionary,
        promises = taskBook,
        records = MacRecords(context),
        deletions = callDeleter,
        topics = topicBook,
        notes = taskBook,
    )
    val callCompanion = CallCompanion(
        callEvents, session.state, { n -> contacts.names(listOf(n))[n] }, macSync::callEvent, appScope,
        appName = { pkg -> AppNames.of(context, pkg) },
    )
    val m4aExport = M4aExport(context, dispatchers)
    val liveText = LiveTranscription(context, transcriptions.model)
    val noteDictation = NoteDictation()
    val dictaphone: Dictaphone = Dictaphone(
        outputs = SafRecordingOutputs(files, journal) { settings.current().folder },
        dispatchers = dispatchers,
        scope = appScope,
        callState = session.state,
        onStart = { task ->
            liveText.start()
            noteDictation.start(task)
        },
        fakeMic = { if (BuildConfig.DEBUG) File(context.getExternalFilesDir(null), "fake-mic.wav").takeIf { it.exists() } else null },
    ) { note ->
        val live = liveText.finish()
        if (note == null) return@Dictaphone
        // Phrases heard live, even when the pass broke off halfway; the open note has put its own in at the cursor.
        note.task?.let { taskBook.attachVoice(it, note.key, noteDictation.rest(it, liveText.state.value.lines).joinToString(" ") { s -> s.text.trim() }) }
        // With the second model the file gives a better transcript than the live pass; live text was a preview then.
        if (live != null && !transcriptions.plainModel.isInstalled()) {
            transcriptions.saveLive(Transcriptions.CallAudio(note.key, note.parts, note.durationMs / 1000.0), live)
        }
        transcriptions.addMarks(note.key, note.marks)
        afterCall.queueTranscriptions(afterCall = true)
        macSync.syncSoon()
    }.also { it.mic.onPcm = liveText::feed }
    val importer = RecordingImporter(
        context, files, recordings, CallLogSource(context), ImportRegistry(File(context.filesDir, "imports.json")),
        target = { settings.current().folder }, dispatchers = dispatchers,
    )
    val callMarks = CallMarks(session.state, appScope)
    val afterCall: AfterCall = AfterCall(
        context, settings, contacts, files, recordings, transcriptions, callDeleter, callCard, macSync, session.state, callMarks, { callEvents.tracker.parties }, appScope,
        topics = { topicBook.topics.value },
        tasks = taskBook,
        importer = importer,
    )

    fun folderName(uri: Uri): String? = runCatching { files.folderName(uri) }.getOrNull()

    /** Name of the chosen SAF folder, or null when recordings go to the default folder. */
    fun customFolderName(folder: Uri?): String? =
        folder?.takeIf { files.isFolderUsable(it) }?.let { files.folderName(it) ?: it.lastPathSegment }

}
