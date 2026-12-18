package dev.timurt.simplerecord.aftercall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.timurt.simplerecord.App
import kotlinx.coroutines.launch

/** Wakes the app when the `:asr` process finished a transcript, so the after-call card fills in at once. */
class TranscriptDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as App).container
        val pending = goAsync()
        container.appScope.launch {
            try {
                container.afterCall.onTranscriptDone()
            } finally {
                pending.finish()
            }
        }
    }
}
