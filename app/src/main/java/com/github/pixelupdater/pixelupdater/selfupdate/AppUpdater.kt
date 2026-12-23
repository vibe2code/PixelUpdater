/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.selfupdate

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.github.pixelupdater.pixelupdater.BuildConfig
import com.github.pixelupdater.pixelupdater.Notifications
import com.github.pixelupdater.pixelupdater.Preferences
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.updater.UpdaterState
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * Updates Pixel Updater itself.
 *
 * The app is part of a root module, so a new version is a module zip that the
 * root manager installs next to the running one and activates on the next boot.
 * What the latest version is comes from the same `release.json` that the root
 * manager reads through the module's `updateJson`.
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val TIMEOUT_MS = 30_000
    private const val MAX_ZIP_SIZE = 100L * 1024 * 1024
    private const val ZIP_NAME = "app_update.zip"

    private val JSON = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Release(
        val version: String,
        val versionCode: Int,
        val zipUrl: String,
    )

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data class Installing(val release: Release) : State

        /** Installed next to the running version, active after a reboot. */
        data class Installed(val version: String) : State

        /** [release] is what could not be installed, null if the check failed. */
        data class Failed(val release: Release?) : State
    }

    /** Outlives the pages: leaving the screen must not abort an install. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Checks unless this process already has a result. */
    fun checkOnce(context: Context) {
        if (_state.value == State.Idle) {
            checkNow(context)
        }
    }

    fun checkNow(context: Context) {
        val appContext = context.applicationContext
        scope.launch { check(appContext) }
    }

    fun installNow(context: Context, release: Release) {
        val appContext = context.applicationContext
        scope.launch { install(appContext, release) }
    }

    /**
     * The periodic run: installs a new version or, when automatic updates are
     * turned off, says once that there is one.
     */
    suspend fun runInBackground(context: Context) {
        val prefs = Preferences(context)
        val release = (check(context) as? State.Available)?.release ?: return
        val notifications = Notifications(context)

        if (prefs.appAutoUpdate) {
            if (install(context, release) is State.Installed) {
                notifications.sendAppUpdateNotification(
                    R.string.app_update_notification_installed,
                    context.getString(R.string.app_update_installed, release.version),
                    offerReboot = true,
                )
            }
        } else if (prefs.appUpdateNotified != release.versionCode) {
            notifications.sendAppUpdateNotification(
                R.string.app_update_notification_available,
                context.getString(R.string.app_update_available, release.version),
                offerReboot = false,
            )
            prefs.appUpdateNotified = release.versionCode
        }
    }

    private suspend fun check(context: Context): State = mutex.withLock {
        _state.value = State.Checking

        val staged = stagedRelease(context)
        val result = try {
            val release = fetchLatest()
            val newest = maxOf(BuildConfig.VERSION_CODE, staged?.versionCode ?: 0)
            Log.i(TAG, "Latest: $release, newest installed: $newest")

            when {
                release.versionCode > newest -> State.Available(release)
                staged != null -> State.Installed(staged.version)
                else -> State.UpToDate
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check for a new app version", e)
            staged?.let { State.Installed(it.version) } ?: State.Failed(release = null)
        }

        _state.value = result
        result
    }

    private suspend fun install(context: Context, release: Release): State = mutex.withLock {
        val staged = stagedRelease(context)
        val zip = File(context.cacheDir, ZIP_NAME)

        val result = try {
            if (staged == null || staged.versionCode < release.versionCode) {
                // The module's install script and an OTA share the root shell and
                // the log directory, so never run both at once.
                if (UpdaterState.running.value != null) {
                    throw IOException("The OTA updater is busy")
                }

                _state.value = State.Downloading(release, 0)
                download(release, zip)

                _state.value = State.Installing(release)
                verify(zip, release)
                installModule(zip, release)

                Preferences(context).setStagedApp(release.version, release.versionCode, bootCount(context))
                Log.i(TAG, "Installed ${release.version}, active after a reboot")
            }
            State.Installed(release.version)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to install ${release.version}", e)
            State.Failed(release)
        } finally {
            zip.delete()
        }

        _state.value = result
        result
    }

    /**
     * The version waiting for a reboot. If the device has booted since and the
     * version is still not running, the user removed it or it did not load, so
     * it no longer counts.
     */
    private fun stagedRelease(context: Context): Release? {
        val prefs = Preferences(context)
        val versionCode = prefs.stagedAppVersionCode

        if (versionCode <= BuildConfig.VERSION_CODE || prefs.stagedAppBootCount != bootCount(context)) {
            return null
        }
        return Release(prefs.stagedAppVersion, versionCode, "")
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "PixelUpdater")

        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            val code = connection.responseCode
            connection.disconnect()
            throw IOException("HTTP $code for $url")
        }
        return connection
    }

    private fun fetchLatest(): Release {
        val connection = open(BuildConfig.APP_UPDATE_URL)
        try {
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            return JSON.decodeFromString<Release>(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun download(release: Release, target: File) {
        // The zip is installed with root, so it may only come from the releases
        // of this project, whatever release.json says.
        if (!release.zipUrl.startsWith(BuildConfig.APP_DOWNLOAD_PREFIX)) {
            throw IOException("Unexpected download location: ${release.zipUrl}")
        }

        val connection = open(release.zipUrl)
        try {
            val total = connection.contentLengthLong
            if (total > MAX_ZIP_SIZE) {
                throw IOException("Unreasonable size: $total")
            }

            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) {
                            break
                        }
                        output.write(buffer, 0, n)
                        done += n
                        if (done > MAX_ZIP_SIZE) {
                            throw IOException("Download is too large")
                        }
                        if (total > 0) {
                            _state.value = State.Downloading(release, (done * 100 / total).toInt())
                        }
                    }
                    if (total > 0 && done != total) {
                        throw IOException("Incomplete download: $done of $total")
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** The zip has to be this module in exactly the announced version. */
    private fun verify(zip: File, release: Release) {
        val props = ZipFile(zip).use { file ->
            val entry = file.getEntry("module.prop") ?: throw IOException("Not a module")
            file.getInputStream(entry).bufferedReader().readLines()
                .filter { '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        }

        if (props["id"] != BuildConfig.APPLICATION_ID) {
            throw IOException("Wrong module: ${props["id"]}")
        }
        if (props["versionCode"]?.toIntOrNull() != release.versionCode) {
            throw IOException("Wrong version: ${props["versionCode"]}")
        }
    }

    private fun installModule(zip: File, release: Release) {
        Shell.getShell()
        if (Shell.isAppGrantedRoot() != true) {
            throw IOException("No root access")
        }

        val path = "'${zip.absolutePath}'"
        val result = Shell.cmd(
            "if command -v magisk >/dev/null 2>&1; then magisk --install-module $path; " +
                    "elif command -v ksud >/dev/null 2>&1; then ksud module install $path; " +
                    "elif command -v apd >/dev/null 2>&1; then apd module install $path; " +
                    "else false; fi",
        ).exec()
        Log.i(TAG, "Installer output:\n${result.out.joinToString("\n")}")

        if (!result.isSuccess) {
            throw IOException("The root manager failed with code ${result.code}")
        }

        // Do not trust the exit code alone.
        val id = BuildConfig.APPLICATION_ID
        val present = Shell.cmd(
            "grep -qs '^versionCode=${release.versionCode}$' " +
                    "/data/adb/modules_update/$id/module.prop /data/adb/modules/$id/module.prop",
        ).exec()
        if (!present.isSuccess) {
            throw IOException("The new version is not in the module directory")
        }
    }
}
