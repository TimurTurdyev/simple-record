package dev.timurt.simplerecord.aftercall

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Imports the dialer's own recordings a little after a call and after the app starts; see AfterCall.importForeign. */
class ImportJob : JobService() {
    @Volatile private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val container = (application as App).container
        running = container.appScope.launch {
            try {
                container.afterCall.importForeign()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        log.i { "import stopped by the system" }
        running?.cancel()
        // The next call or app start runs it again.
        return false
    }

    companion object {
        private val log = Logger("Import")
        private const val JOB_ID = 5001

        /** Scheduling replaces a job with the same id and stops it if it runs, unless [replace] is false. */
        fun schedule(context: Context, delayMs: Long, replace: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!replace && scheduler.getPendingJob(JOB_ID) != null) {
                log.d { "import already scheduled" }
                return
            }
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, ImportJob::class.java))
                    .setMinimumLatency(delayMs)
                    .build(),
            )
            log.d { "import scheduled in ${delayMs / 1000}s" }
        }
    }
}
