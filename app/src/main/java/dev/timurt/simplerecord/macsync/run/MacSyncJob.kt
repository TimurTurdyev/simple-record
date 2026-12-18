package dev.timurt.simplerecord.macsync.run

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.macsync.MacSync
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import java.util.concurrent.TimeUnit

/** Sends recordings to the Mac when the phone is on Wi-Fi: soon after a call and every few hours. */
class MacSyncJob : JobService() {
    private val running = HashMap<Int, Job>()
    @Volatile private var stopping = false

    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId == REARM_ID) {
            WifiArrival.watch(this)
            return false
        }
        val container = (application as App).container
        stopping = false
        running[params.jobId] = container.appScope.launch {
            val outcome = try {
                container.macSync.sync(params.network) { stopping }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e(e) { "sync failed" }
                MacSync.Outcome.Retry
            }
            // Periodic jobs come back by themselves.
            jobFinished(params, outcome == MacSync.Outcome.Retry && params.jobId == SOON_ID)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopping = true
        running.remove(params.jobId)?.cancel()
        return params.jobId == SOON_ID
    }

    companion object {
        private val log = Logger("MacSyncJob")
        private const val SOON_ID = 4001
        private const val PERIODIC_ID = 4002
        private const val REARM_ID = 4003
        private val REARM_DELAY_MS = TimeUnit.MINUTES.toMillis(15)

        /** Watches for Wi-Fi again a bit later; see [WifiArrival] for why not right away. */
        fun scheduleRearm(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(REARM_ID, ComponentName(context, MacSyncJob::class.java))
                    .setMinimumLatency(REARM_DELAY_MS)
                    .build(),
            )
        }

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val component = ComponentName(context, MacSyncJob::class.java)
            scheduler.schedule(
                JobInfo.Builder(SOON_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(5), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build(),
            )
            if (scheduler.getPendingJob(PERIODIC_ID) == null) {
                scheduler.schedule(
                    JobInfo.Builder(PERIODIC_ID, component)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                        .setPeriodic(TimeUnit.HOURS.toMillis(4))
                        .setPersisted(true)
                        .build(),
                )
            }
            log.d { "sync scheduled" }
        }

        fun cancel(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            scheduler.cancel(SOON_ID)
            scheduler.cancel(PERIODIC_ID)
            scheduler.cancel(REARM_ID)
        }
    }
}
