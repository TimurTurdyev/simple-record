package dev.timurt.simplerecord.recording.marks

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.timurt.simplerecord.App

/** "Mark" in the recording notification: marks the call without opening the app. */
class MarkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as App).container.callMarks.add()
    }

    companion object {
        fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, MarkReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
