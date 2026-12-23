/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.selfupdate

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.github.pixelupdater.pixelupdater.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Looks for a new version of the app once a day. */
class AppUpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try {
                AppUpdater.runInBackground(applicationContext)
            } catch (e: Exception) {
                Log.e(TAG, "Background app update failed", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val TAG = "AppUpdateJob"

        /** [com.github.pixelupdater.pixelupdater.updater.UpdaterJob] uses 1 and 2. */
        private const val JOB_ID = 3
        private const val INTERVAL_MS = 24L * 60 * 60 * 1000

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val networkType = if (Preferences(context).requireUnmetered) {
                JobInfo.NETWORK_TYPE_UNMETERED
            } else {
                JobInfo.NETWORK_TYPE_ANY
            }

            val job = JobInfo.Builder(JOB_ID, ComponentName(context, AppUpdateJob::class.java))
                .setRequiredNetworkType(networkType)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .setPeriodic(INTERVAL_MS)
                .build()

            // Scheduling an identical job again would restart its period.
            val pending = scheduler.getPendingJob(JOB_ID)
            if (pending != null && pending.requiredNetwork == job.requiredNetwork) {
                return
            }

            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                Log.w(TAG, "Failed to schedule the app update job")
            }
        }
    }
}
