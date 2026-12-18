package dev.timurt.simplerecord.ui

import android.net.ConnectivityManager
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.AppContainer
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.DetectionMode
import android.os.Build
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.settings.ui.CompatibilityReport
import dev.timurt.simplerecord.recording.policy.CaptureEngine
import dev.timurt.simplerecord.recording.policy.CellularSource
import dev.timurt.simplerecord.recording.policy.WifiCallingSource
import dev.timurt.simplerecord.onboarding.SetupChecks
import dev.timurt.simplerecord.onboarding.SetupState
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.settings.data.Settings
import dev.timurt.simplerecord.transcription.model.SpeechModel
import dev.timurt.simplerecord.macsync.net.MacEndpoint
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import dev.timurt.simplerecord.core.adb.PairingService
import dev.timurt.simplerecord.core.shell.ShellStatus
import androidx.annotation.StringRes
import dev.timurt.simplerecord.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

class MainViewModel(private val container: AppContainer) : ViewModel() {
    private val context = container.context

    val recording: StateFlow<RecordingState> = container.session.state

    val shellStatus: StateFlow<ShellStatus> = container.shell.status

    val adbCommand: String = container.shell.adbCommand

    val adbPaired: StateFlow<Boolean> = container.wirelessAdb.paired

    private val _setup = MutableStateFlow(SetupState(ongoingCalls = true, phonePermissions = true))
    val setup: StateFlow<SetupState> = _setup.asStateFlow()


    val wirelessDebuggingOn: StateFlow<Boolean> = container.wirelessAdb.wirelessDebuggingChanges()
        .stateIn(viewModelScope, SharingStarted.Eagerly, container.wirelessAdb.isWirelessDebuggingOn())

    data class ReadinessInfo(val readiness: Readiness, @StringRes val reason: Int? = null)

    /** What the status card says while no call is being recorded. */
    val readiness: StateFlow<ReadinessInfo> = combine(
        container.shell.status, container.wirelessAdb.paired, wirelessDebuggingOn, _setup, container.settings.settings,
    ) { shell, paired, wirelessOn, setup, settings ->
        when {
            settings.detectionMode == DetectionMode.InCall && !setup.ongoingCalls ->
                ReadinessInfo(Readiness.NotReady, R.string.reason_ongoing_calls)
            settings.detectionMode == DetectionMode.PhoneState && !setup.phonePermissions ->
                ReadinessInfo(Readiness.NotReady, R.string.reason_phone_permissions)
            shell == ShellStatus.Running -> ReadinessInfo(Readiness.Ready)
            paired && wirelessOn -> ReadinessInfo(Readiness.StartsOnCall)
            !paired -> ReadinessInfo(Readiness.NotReady, R.string.reason_not_paired)
            else -> ReadinessInfo(Readiness.NotReady, R.string.reason_wireless_off)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ReadinessInfo(Readiness.Ready))

    fun startPairing() {
        log.i { "pairing started" }
        PairingService.start(context)
    }

    val settings: StateFlow<Settings> = container.settings.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings())


    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Re-reads everything the user may have changed in system settings. */
    fun refresh() {
        viewModelScope.launch {
            val folder = container.settings.current().folder
            val folderName = withContext(container.dispatchers.io) { container.customFolderName(folder) }
            _setup.update {
                it.copy(
                    notifications = SetupChecks.notificationsGranted(context),
                    phonePermissions = SetupChecks.phonePermissionsGranted(context),
                    ongoingCalls = container.ongoingCalls.isGranted(),
                    batteryUnrestricted = SetupChecks.batteryUnrestricted(context),
                    customFolderName = folderName,
                    contacts = container.contacts.granted(),
                )
            }
            log.d { "setup ${_setup.value}" }
        }
    }

    suspend fun shellHealth() = container.shell.health()

    suspend fun compatibility(): CompatibilityReport {
        val settings = container.settings.current()
        return CompatibilityReport(
            appVersion = BuildConfig.VERSION_NAME,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            release = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            display = Build.DISPLAY,
            detection = settings.detectionMode,
            ongoingCalls = container.ongoingCalls.isGranted(),
            capture = settings.capture,
            verdicts = container.captureVerdicts.recent(),
            shell = shellHealth(),
        )
    }

    suspend fun restartShell() {
        runCatching { container.shell.restart() }.onFailure { log.e(it) { "shell restart failed" } }
    }

    fun startShell() = runBusy {
        runCatching { container.shell.connect() }
            .onFailure { log.e(it) { "shell process did not start" } }
    }

    fun grantOngoingCalls() = runBusy {
        val granted = runCatching { container.ongoingCalls.grant() }
            .onFailure { log.e(it) { "ongoing calls grant failed" } }
            .getOrDefault(false)
        log.i { "ongoing calls access granted=$granted" }
    }

    fun setFolder(uri: Uri) = runBusy {
        keepAccess(uri)
        container.settings.setFolder(uri)
        log.i { "recordings folder chosen" }
    }

    /** Write access too: an import can be told to delete the original afterwards. */
    private fun keepAccess(uri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
    }

    fun setKeepWirelessDebugging(on: Boolean) = viewModelScope.launch { container.settings.setKeepWirelessDebugging(on) }

    fun setImportFolder(uri: Uri) = runBusy {
        keepAccess(uri)
        container.settings.setImportFolder(uri)
    }

    fun clearImportFolder() = runBusy { container.settings.setImportFolder(null) }

    fun setImportMemoFolder(uri: Uri) = runBusy {
        keepAccess(uri)
        container.settings.setImportMemoFolder(uri)
    }

    fun clearImportMemoFolder() = runBusy { container.settings.setImportMemoFolder(null) }

    fun setImportAuto(on: Boolean) = viewModelScope.launch { container.settings.setImportAuto(on) }

    fun setImportDeleteOriginals(on: Boolean) = viewModelScope.launch { container.settings.setImportDeleteOriginals(on) }

    /** A folder chosen by an older build is read-only: deleting an original there would quietly fail. */
    fun canDeleteOriginals(): Boolean {
        val folders = listOfNotNull(settings.value.importFolder, settings.value.importMemoFolder)
        val granted = context.contentResolver.persistedUriPermissions
        return folders.isNotEmpty() && folders.all { folder -> granted.any { it.uri == folder && it.isWritePermission } }
    }

    suspend fun importSourcesSize() = container.afterCall.importSourcesSize()

    suspend fun lastImport() = container.importer.lastRun()

    /** In the app scope: a big archive takes a while and should not stop when the screen closes. */
    suspend fun importNow() = container.appScope.async { container.afterCall.importForeign() }.await()

    val importing = container.afterCall.importing

    /** A provider query: off the main thread. */
    suspend fun importFolderName(uri: Uri): String? = withContext(container.dispatchers.io) { container.folderName(uri) }

    val modelState = container.transcriptions.modelState
    val modelSize: Long get() = container.transcriptions.model.sizeBytes()

    private val _importResult = MutableSharedFlow<SpeechModel.ImportResult>(extraBufferCapacity = 1)
    val importResult: SharedFlow<SpeechModel.ImportResult> = _importResult

    /** Runs in the app scope: a 170 MB archive takes a while and must not stop when the screen goes away. */
    fun importModel(uris: List<Uri>) {
        if (uris.isEmpty()) return
        container.appScope.launch {
            val result = container.transcriptions.importModel(uris)
            _importResult.emit(result)
            if (result == SpeechModel.ImportResult.Done) container.afterCall.queueTranscriptions()
        }
    }

    fun downloadModel() {
        container.appScope.launch {
            val result = container.transcriptions.downloadModel()
            _importResult.emit(result)
            if (result == SpeechModel.ImportResult.Done) container.afterCall.queueTranscriptions()
        }
    }

    fun cancelModelDownload() = container.transcriptions.cancelDownload()

    val plainState = container.transcriptions.plainState
    val plainSize: Long get() = container.transcriptions.plainModel.sizeBytes()

    val dictionary = container.transcriptions.dictionary

    val voiceState = container.transcriptions.voiceState

    fun downloadVoiceModel() {
        container.appScope.launch { _importResult.emit(container.transcriptions.downloadVoiceModel()) }
    }

    fun deleteVoiceModel() {
        container.appScope.launch { container.transcriptions.deleteVoiceModel() }
    }

    fun loadDictionary() {
        viewModelScope.launch { container.transcriptions.loadDictionary() }
    }

    fun addWords(text: String) {
        viewModelScope.launch {
            container.transcriptions.addWords(text)
            container.macSync.syncSoon()
        }
    }

    fun removeWord(key: String) {
        viewModelScope.launch {
            container.transcriptions.removeWord(key)
            container.macSync.syncSoon()
        }
    }

    fun downloadPlainModel() {
        container.appScope.launch { _importResult.emit(container.transcriptions.downloadPlainModel()) }
    }

    /** Mobile data may cost money; the sheet asks before a 170 MB download there. */
    fun onMeteredNetwork(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.isActiveNetworkMetered
    }

    val macLink = container.macSync.store.link.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun macsInNetwork() = container.macSync.discovery.macs()

    suspend fun pairMac(mac: MacEndpoint, code: String) = container.macSync.pair(mac, code)

    suspend fun checkMac() = container.macSync.check()

    fun unpairMac() = viewModelScope.launch { container.macSync.unpair() }

    fun setMacSyncEnabled(on: Boolean) = viewModelScope.launch { container.macSync.setEnabled(on) }

    fun syncMacNow() = viewModelScope.launch { container.macSync.syncSoon() }

    val macProgress = container.macSync.progress

    val callMarks = container.callMarks.marks

    /** The voice note going on in the background, for the bar on the main screens. */
    val memoState = container.dictaphone.session.state
    val memoMs = container.dictaphone.mic.recordedMs
    val memoPaused = container.dictaphone.mic.paused

    /** Marks this moment of the call being recorded; null when nothing is recorded yet. */
    fun markCall(): Long? = container.callMarks.add()

    fun setCallNote(atMs: Long, text: String) = container.callMarks.setNote(atMs, text)

    fun removeCallMark(atMs: Long) = container.callMarks.remove(atMs)

    fun deleteModel() = viewModelScope.launch { container.transcriptions.deleteModel() }

    fun setSkipShortCalls(seconds: Int) = viewModelScope.launch { container.settings.setSkipShortCalls(seconds) }

    fun setSkipShortUnknownOnly(on: Boolean) = viewModelScope.launch { container.settings.setSkipShortUnknownOnly(on) }

    fun finishSetup() = viewModelScope.launch { container.settings.setSetupSeen() }

    fun setAutostartChecked() = viewModelScope.launch { container.settings.setAutostartChecked() }

    fun setAfterCallCard(on: Boolean) = viewModelScope.launch { container.settings.setAfterCallCard(on) }

    fun setTaskDigest(on: Boolean) = viewModelScope.launch {
        container.settings.setTaskDigest(on)
        container.taskDigest.schedule()
    }

    fun setTaskDigestHour(hour: Int) = viewModelScope.launch {
        container.settings.setTaskDigestHour(hour)
        container.taskDigest.schedule()
    }

    fun setHideSpam(on: Boolean) = viewModelScope.launch { container.settings.setHideSpam(on) }

    fun setDeleteSpam(on: Boolean) = viewModelScope.launch { container.settings.setDeleteSpam(on) }

    fun setTranscribeAfterCall(on: Boolean) = viewModelScope.launch { container.settings.setTranscribeAfterCall(on) }

    fun setTranscribeOnCharging(on: Boolean) = viewModelScope.launch { container.settings.setTranscribeOnCharging(on) }

    fun setKnownNetworksOnly(on: Boolean) = viewModelScope.launch { container.settings.setKnownNetworksOnly(on) }

    fun clearKnownNetworks() = viewModelScope.launch { container.settings.clearKnownNetworks() }

    fun resetFolder() = runBusy {
        container.settings.resetFolder()
    }

    fun setDetectionMode(mode: DetectionMode) = runBusy {
        container.settings.setDetectionMode(mode)
    }

    suspend fun recentLogLines(): List<String> = withContext(container.dispatchers.io) {
        val fileLog = (context.applicationContext as App).fileLog
        fileLog.flush()
        listOf(fileLog.previous, fileLog.current).filter { it.exists() }
            .flatMap { it.readLines() }
            .takeLast(LOG_LINES)
    }

    fun exportLogs(uri: Uri) = runBusy {
        val fileLog = (context.applicationContext as App).fileLog
        val written = withContext(container.dispatchers.io) {
            fileLog.flush()
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    listOf(fileLog.previous, fileLog.current).filter { it.exists() }.forEach { f -> f.inputStream().use { it.copyTo(out) } }
                }
            }.onFailure { log.e(it) { "log export failed" } }.isSuccess
        }
        log.i { "logs exported ok=$written" }
    }

    fun detectionSupported(mode: DetectionMode) = container.detectionComponents.supported(mode)

    fun setCaptureEngine(engine: CaptureEngine) = viewModelScope.launch { container.settings.setCaptureEngine(engine) }

    fun setCellularSource(source: CellularSource) = viewModelScope.launch { container.settings.setCellularSource(source) }

    fun setWifiCallingSource(source: WifiCallingSource) = viewModelScope.launch { container.settings.setWifiCallingSource(source) }

    fun setRecordMessengers(on: Boolean) = viewModelScope.launch { container.settings.setRecordMessengers(on) }

    fun describe(state: RecordingState.Failed) = container.notifications.describe(state.failure)

    private fun runBusy(block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
            } finally {
                _busy.value = false
                refresh()
            }
        }
    }

    private companion object {
        val log = Logger("MainViewModel")
        const val LOG_LINES = 1500
    }
}
