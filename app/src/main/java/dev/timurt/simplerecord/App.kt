package dev.timurt.simplerecord

import android.app.Application
import android.os.Process
import dev.timurt.simplerecord.core.logging.FileLogSink
import dev.timurt.simplerecord.core.logging.LogLevel
import dev.timurt.simplerecord.core.logging.LogcatSink
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellStatus
import dev.timurt.simplerecord.transcription.run.AsrProcess
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class App : Application() {
    lateinit var container: AppContainer
        private set

    private val ready = CountDownLatch(1)

    /** For binder threads: the shell can call in while [onCreate] is still building the container. */
    fun awaitContainer(timeoutMs: Long): AppContainer? =
        if (ready.await(timeoutMs, TimeUnit.MILLISECONDS)) container else null

    lateinit var fileLog: FileLogSink
        private set

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val startedAt = System.currentTimeMillis()
        Logger.minLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.INFO
        if (getProcessName().endsWith(AsrProcess.SUFFIX)) {
            // The transcription process needs only logging; recording and the shell stay in the main one.
            fileLog = FileLogSink(File(filesDir, "logs"), LogcatSink, ASR_LOG)
            Logger.sink = fileLog
            log.i { "asr process start pid=${Process.myPid()}" }
            return
        }
        fileLog = FileLogSink(File(filesDir, "logs"), LogcatSink)
        Logger.sink = fileLog
        log.i { "start pid=${Process.myPid()} version=${BuildConfig.VERSION_NAME} level=${Logger.minLevel}" }
        container = AppContainer(this)
        ready.countDown()
        container.notifications.ensureChannels()
        container.callCard.ensureChannel()
        container.taskDigest.ensureChannel()
        container.appScope.launch { container.taskDigest.schedule() }
        container.coordinator.start()
        container.voipCalls.start()
        container.appScope.launch(container.dispatchers.io) {
            runCatching { container.recovery.scan(beforeMs = startedAt) }
                .onFailure { log.e(it) { "recovery scan failed" } }
        }
        container.appScope.launch { container.shell.ensureRunning("app start") }
        container.appScope.launch { container.macSync.syncSoon() }
        container.appScope.launch { container.macSync.keepCableMark() }
        container.appScope.launch {
            container.wirelessAdb.wirelessDebuggingChanges().collect { on ->
                if (on) container.shell.ensureRunning("wireless debugging on")
            }
        }
        container.appScope.launch {
            container.shell.status.collect { status ->
                if (status != ShellStatus.Running) return@collect
                container.notifications.hideShellNotReady()
                container.detectionHealth.check("shell attached")
            }
        }
        container.appScope.launch {
            container.settings.settings.map { it.detectionMode }.distinctUntilChanged().collect { mode ->
                container.detectionComponents.apply(mode)
            }
        }
        container.afterCall.start()
        container.appScope.launch { container.afterCall.scheduleImport(IMPORT_AT_START_MS, replace = false) }
        container.callCompanion.start()
        container.appScope.launch {
            // A finished transcript may hold days and hours to put on the task list.
            container.transcriptions.changes.debounce(TASKS_DEBOUNCE_MS).collect {
                runCatching { container.taskBook.refresh() }.onFailure { log.w(it) { "tasks not refreshed" } }
            }
        }
    }

    private companion object {
        val log = Logger("App")
        const val TASKS_DEBOUNCE_MS = 2_000L
        const val IMPORT_AT_START_MS = 30_000L
        const val ASR_LOG = "asr.log"
    }
}
