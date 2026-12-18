package dev.timurt.simplerecord.transcription.run

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Works through the queue while the phone charges. Lives in the `:asr` process. */
class TranscriptionJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var stopping = false

    override fun onStartJob(params: JobParameters): Boolean {
        log.i { "charging job started" }
        stopping = false
        scope.launch {
            try {
                AsrProcess.runner(this@TranscriptionJob).run(wait = false, background = true, shouldStop = { stopping }) { _, _, _ -> }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        log.i { "charging job stopped" + if (Build.VERSION.SDK_INT >= 31) ", reason=${params.stopReason}" else "" }
        stopping = true
        return true
    }

    override fun onDestroy() {
        scope.cancel()
    }

    companion object {
        private val log = Logger("TranscriptionJob")
        private const val JOB_ID = 3002
        private const val SOON_ID = 3003

        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, TranscriptionJob::class.java))
                .setRequiresCharging(true)
                .setPersisted(true)
                .build()
            val result = context.getSystemService(JobScheduler::class.java).schedule(job)
            log.d { "charging job scheduled, result=$result" }
        }

        /** Right after a call, without waiting for the charger; a minute of call is a few seconds of work. */
        fun scheduleSoon(context: Context) {
            val job = JobInfo.Builder(SOON_ID, ComponentName(context, TranscriptionJob::class.java))
                .setRequiresBatteryNotLow(true)
                .build()
            val result = context.getSystemService(JobScheduler::class.java).schedule(job)
            log.d { "after-call job scheduled, result=$result" }
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }
    }
}
