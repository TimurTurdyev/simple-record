package dev.timurt.simplerecord.shell.voip

import android.annotation.SuppressLint
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.audio.ShellContext
import dev.timurt.simplerecord.shell.audio.ShellWorkarounds
import java.lang.reflect.Method
import java.util.concurrent.Executor

/**
 * Notices messenger calls that never tell Telecom (WhatsApp, Telegram) by the audio mode and other apps' recordings.
 * Lives as long as the shell process; [onChange] runs on the watcher's own thread.
 */
internal class VoipWatcher(private val onChange: (change: VoipCallState.Change, startedAtWallMs: Long) -> Unit) {
    private val thread = HandlerThread("shell-voip").apply { start() }
    private val handler = Handler(thread.looper)
    private val state = VoipCallState(setOf(ShellContext.PACKAGE_NAME, BuildConfig.APPLICATION_ID))
    private var audio: AudioManager? = null
    private var mode = AudioManager.MODE_NORMAL
    private var recording = false
    private var ticking = false
    private var lastSentAt = 0L

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = onRecordings(configs)
    }

    fun start() {
        handler.post {
            runCatching {
                val manager = ShellWorkarounds.context.getSystemService(AudioManager::class.java)
                audio = manager
                manager.registerAudioRecordingCallback(recordingCallback, handler)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    manager.addOnModeChangedListener(Executor { handler.post(it) }) { onMode(it) }
                }
                onMode(manager.mode)
                onRecordings(manager.activeRecordingConfigurations)
                log.i { "voip watcher started sdk=${Build.VERSION.SDK_INT}" }
            }.onFailure { log.e(it) { "voip watcher off: messenger calls without Telecom go unnoticed" } }
        }
    }

    private fun onMode(value: Int) {
        if (value != mode) log.d { "audio mode $mode -> $value" }
        mode = value
        apply(state.onMode(value == AudioManager.MODE_IN_COMMUNICATION, now()))
    }

    private fun onRecordings(configs: List<AudioRecordingConfiguration>) {
        val packages = configs.filter { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION }.map(::packageOf)
        recording = packages.isNotEmpty()
        apply(state.onRecordings(packages, now()))
    }

    private fun apply(changes: List<VoipCallState.Change>) {
        changes.forEach { change ->
            when (change) {
                is VoipCallState.Change.Started -> log.i { "voip started pkg=${change.pkg}" }
                is VoipCallState.Change.Ended -> log.i { "voip ended pkg=${change.pkg} after=${change.durationMs / 1000}s" }
            }
            send(change)
        }
        scheduleTick()
    }

    private fun send(change: VoipCallState.Change) {
        lastSentAt = now()
        onChange(change, System.currentTimeMillis() - (now() - state.activeSinceMs))
    }

    // Android 11 has no mode listener: the mode is polled, but only while something looks like a call.
    private fun scheduleTick() {
        val pollMode = Build.VERSION.SDK_INT < Build.VERSION_CODES.S && (mode != AudioManager.MODE_NORMAL || recording)
        if (ticking || !(state.needsTicks || pollMode)) return
        ticking = true
        handler.postDelayed(::tick, TICK_MS)
    }

    private fun tick() {
        ticking = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) audio?.let { onMode(it.mode) }
        apply(state.tick(now()))
        // A messenger call never restarts a killed app by itself, so the call is repeated until it ends.
        if (state.active && now() - lastSentAt >= REPEAT_MS) send(VoipCallState.Change.Started(state.activePkg, state.activeSinceMs))
    }

    private fun now() = SystemClock.elapsedRealtime()

    private fun packageOf(config: AudioRecordingConfiguration): String? =
        runCatching { clientPackage?.invoke(config) as String? }.getOrNull()?.takeIf { it.isNotEmpty() }

    private companion object {
        val log = Logger("Voip")
        const val TICK_MS = 1_000L
        const val REPEAT_MS = 10_000L

        @SuppressLint("DiscouragedPrivateApi")
        val clientPackage: Method? = runCatching {
            AudioRecordingConfiguration::class.java.getDeclaredMethod("getClientPackageName").apply { isAccessible = true }
        }.getOrNull()
    }
}
