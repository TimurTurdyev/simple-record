package dev.timurt.simplerecord.shell.audio

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import dev.timurt.simplerecord.core.logging.Logger

/**
 * AudioRecord on one of the voice sources, PCM16 at [SAMPLE_RATE]. VOICE_CALL is stereo to keep the HAL's layout,
 * the others are mono. Follows scrcpy v4.0 AudioDirectCapture (Apache-2.0).
 */
internal object VoiceSource {
    const val SAMPLE_RATE = 48_000
    private const val SHELL_ACTIVITY = "com.android.shell.HeapDumpActivity"
    private const val START_ATTEMPTS = 5
    private const val START_RETRY_MS = 100L
    private val log = Logger("ShellAudio")

    @SuppressLint("MissingPermission")
    fun open(source: Int, stereo: Boolean): PcmSource {
        val channelConfig = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val channels = if (stereo) 2 else 1
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelConfig, AudioFormat.ENCODING_PCM_16BIT)
        val context = ShellWorkarounds.context
        val record = try {
            AudioRecord.Builder().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setContext(context)
                setAudioSource(source)
                setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(channelConfig)
                        .build(),
                )
                if (minBuffer > 0) setBufferSizeInBytes(minBuffer * 8)
                // A privacy-sensitive capture silences the messenger's own microphone: the other side stops hearing the user.
                if (isMic(source)) setPrivacySensitive(false)
            }.build()
        } catch (e: NullPointerException) {
            log.w(e) { "AudioRecord.Builder failed, building it by hand" }
            val mask = if (stereo) AudioFormat.CHANNEL_IN_LEFT or AudioFormat.CHANNEL_IN_RIGHT else AudioFormat.CHANNEL_IN_MONO
            ShellWorkarounds.createAudioRecord(source, SAMPLE_RATE, channelConfig, channels, mask, AudioFormat.ENCODING_PCM_16BIT)
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw UnsupportedOperationException("AudioRecord for source $source not initialized")
        }
        return PcmSource(record, channels, nameOf(source))
    }

    private fun isMic(source: Int) = source == MediaRecorder.AudioSource.MIC || source == MediaRecorder.AudioSource.VOICE_COMMUNICATION

    fun nameOf(source: Int): String = when (source) {
        MediaRecorder.AudioSource.VOICE_CALL -> "voice-call"
        MediaRecorder.AudioSource.VOICE_UPLINK -> "uplink"
        MediaRecorder.AudioSource.VOICE_DOWNLINK -> "downlink"
        MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "voice-communication"
        MediaRecorder.AudioSource.MIC -> "mic"
        else -> "source-$source"
    }

    /**
     * Android 11 lets only the foreground uid record. The shell user is foreground while one of
     * com.android.shell's activities is on screen, so one is shown for the start. Other versions just run [open].
     */
    fun <T> startInForeground(open: () -> T): T {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.R) return open()
        startShellActivity()
        try {
            var attempt = 0
            while (true) {
                Thread.sleep(START_RETRY_MS)
                try {
                    return open()
                } catch (e: UnsupportedOperationException) {
                    if (++attempt >= START_ATTEMPTS) throw e
                    log.d { "capture did not start in the foreground, retry $attempt" }
                }
            }
        } finally {
            forceStopShell()
        }
    }

    @SuppressLint("PrivateApi")
    private fun activityManager(): Any = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!

    @SuppressLint("PrivateApi")
    private fun startShellActivity() = runCatching {
        val intent = Intent(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(ShellContext.PACKAGE_NAME, SHELL_ACTIVITY))
        val am = activityManager()
        val int = Int::class.javaPrimitiveType
        am.javaClass.getMethod(
            "startActivityAsUser", Class.forName("android.app.IApplicationThread"), String::class.java, Intent::class.java, String::class.java,
            IBinder::class.java, String::class.java, int, int, Class.forName("android.app.ProfilerInfo"), Bundle::class.java, int,
        ).invoke(am, null, ShellContext.PACKAGE_NAME, intent, null, null, null, 0, 0, null, null, USER_CURRENT)
    }.onFailure { log.w(it) { "cannot show the shell activity" } }

    private fun forceStopShell() = runCatching {
        val am = activityManager()
        am.javaClass.getMethod("forceStopPackage", String::class.java, Int::class.javaPrimitiveType).invoke(am, ShellContext.PACKAGE_NAME, USER_CURRENT)
    }.onFailure { log.w(it) { "cannot close the shell activity" } }

    private const val USER_CURRENT = -2
}
