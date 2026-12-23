/*
 * SPDX-FileCopyrightText: 2023 Pixel Updater contributors
 * SPDX-FileCopyrightText: 2022-2023 Andrew Gunnerson
 * SPDX-FileContributor: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 * Based on BCR code.
 */

package com.github.pixelupdater.pixelupdater

import android.app.Application
import android.content.Context
import android.util.Log
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdateJob
import com.github.pixelupdater.pixelupdater.updater.UpdaterJob
import com.github.pixelupdater.pixelupdater.updater.UpdaterState
import com.google.android.material.color.DynamicColors
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.DelicateCoroutinesApi
import java.io.File

class MainApplication : Application() {
    private val TAG = MainApplication::class.java.simpleName

    companion object {
        init {
            Shell.enableVerboseLogging = BuildConfig.DEBUG
            Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER or Shell.FLAG_REDIRECT_STDERR).setTimeout(10))
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Anything the previous run stored (last check result, cached update) is
        // older than this, so the home page opens on "not checked".
        UpdaterState.sessionStartedAt = System.currentTimeMillis()

        val oldCrashHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val logcatFile = LogLocation.file(this, "crash.log")

                Log.e(TAG, "Saving logcat to $logcatFile due to uncaught exception in $t", e)

                ProcessBuilder("logcat", "-d", "*:V")
                    .redirectOutput(logcatFile)
                    .redirectErrorStream(true)
                    .start()
                    .waitFor()
            } catch (t2: Throwable) {
                // Never let saving the crash log hide the original crash.
                Log.e(TAG, "Failed to save crash log", t2)
            } finally {
                oldCrashHandler?.uncaughtException(t, e)
            }
        }

        // Enable Material You colors
        DynamicColors.applyToActivitiesIfAvailable(this)

        // Interface language (defaults to the system language)
        AppLocale.applyStored(this)

        Notifications(this).updateChannels()

        // The local OTA file selection is not kept across process restarts: the
        // persisted read permission for a content URI is not guaranteed to
        // survive, and the expected behavior is to fall back to the configured
        // update URL (or the official OTA page when it is empty) on the next
        // launch. Clearing via the setter also invalidates otaCache and the
        // cached-copy marker.
        Preferences(this).apply {
            if (otaLocalUri != null) {
                otaLocalUri = null
                Log.i(TAG, "Cleared local OTA file selection from previous session")
            }
        }

        UpdaterJob.schedulePeriodic(this, false)
        AppUpdateJob.schedule(this)
    }

    override fun onTerminate() {
        super.onTerminate()
        // This is only called in emulator, but added for completeness
        cleanupScheduledJobs()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        // Deliberately does nothing. Trimming memory (TRIM_MEMORY_MODERATE and
        // above) happens routinely while the app sits in the background, and
        // cancelling the jobs here silently stopped the periodic update check:
        // the app only re-schedules them when its process starts again, which
        // may not happen for days.
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun cleanupScheduledJobs() {
        Log.d(TAG, "Application terminating, cleaning up scheduled jobs")
        try {
            UpdaterJob.cancelAllJobs(applicationContext)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clean up scheduled jobs", e)
        }
    }
}
