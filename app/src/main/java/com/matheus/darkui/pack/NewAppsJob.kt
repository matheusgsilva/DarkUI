package com.matheus.darkui.pack

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlin.concurrent.thread

/**
 * Looks for new apps about once an hour. Android does not wake an app up when
 * another one is installed, so it has to look by itself.
 */
class NewAppsJob : JobService() {
    companion object {
        private const val ID = 1
        private const val HOUR = 60 * 60 * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, NewAppsJob::class.java))
                    .setPeriodic(HOUR)
                    .setPersisted(true)
                    .build()
            )
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            runCatching { NewApps(applicationContext).check() }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
