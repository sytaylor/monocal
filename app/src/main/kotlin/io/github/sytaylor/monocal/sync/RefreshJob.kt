package io.github.sytaylor.monocal.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract
import io.github.sytaylor.monocal.widget.AgendaWidget

/**
 * Wakes when any calendar on the phone changes and refreshes the widget.
 * Content-triggered jobs fire once, so each run schedules the next.
 */
class RefreshJob : JobService() {

    companion object {
        private const val ID = 4101

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val job = JobInfo.Builder(ID, ComponentName(ctx, RefreshJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(2_000)
                .setTriggerContentMaxDelay(15_000)
                .build()
            try { js.schedule(job) } catch (e: Exception) { android.util.Log.w("Monocal", "could not schedule refresh", e) }
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        AgendaWidget.refreshAll(applicationContext)
        schedule(applicationContext)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
