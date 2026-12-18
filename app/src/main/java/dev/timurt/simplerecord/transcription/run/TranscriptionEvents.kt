package dev.timurt.simplerecord.transcription.run

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** The `:asr` process tells the app that the queue or a transcript changed. */
object TranscriptionEvents {
    private const val ACTION = "dev.timurt.simplerecord.TRANSCRIPTS_CHANGED"
    const val ACTION_JOB_DONE = "dev.timurt.simplerecord.TRANSCRIPT_DONE"

    fun send(context: Context) {
        context.sendBroadcast(Intent(ACTION).setPackage(context.packageName))
    }

    /**
     * A job finished. Goes to a manifest receiver: Android 14 holds broadcasts for code-registered receivers
     * while the app is cached, which it is right after a call, so the after-call card would wait for the user.
     */
    fun sendJobDone(context: Context) {
        context.sendBroadcast(Intent(ACTION_JOB_DONE).setPackage(context.packageName))
    }

    fun changes(context: Context): Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }
}
