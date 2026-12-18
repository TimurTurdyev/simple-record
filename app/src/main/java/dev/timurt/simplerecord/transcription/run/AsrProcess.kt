package dev.timurt.simplerecord.transcription.run

import android.content.Context

/** Singletons of the `:asr` process; the app's container is not created there. */
object AsrProcess {
    const val SUFFIX = ":asr"

    /** A note is transcribed as it is recorded; the queue steps aside so the two do not hold two models. */
    @Volatile var liveRunning = false

    @Volatile private var runner: TranscriptionRunner? = null
    @Volatile private var notifications: AsrNotifications? = null

    fun runner(context: Context): TranscriptionRunner =
        runner ?: synchronized(this) { runner ?: TranscriptionRunner(context.applicationContext).also { runner = it } }

    fun notifications(context: Context): AsrNotifications =
        notifications ?: synchronized(this) { notifications ?: AsrNotifications(context.applicationContext).also { notifications = it } }
}
