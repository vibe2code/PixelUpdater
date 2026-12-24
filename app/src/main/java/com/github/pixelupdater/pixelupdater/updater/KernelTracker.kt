/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.updater

import android.content.Context
import android.util.Log
import com.github.pixelupdater.pixelupdater.Notifications
import com.github.pixelupdater.pixelupdater.Preferences
import com.github.pixelupdater.pixelupdater.R
import com.topjohnwu.superuser.Shell

/**
 * The two independent kernel-tracking passes that piggy-back on the periodic
 * update check:
 *
 *  * the **kernel track** notifies when a newer custom-kernel release is out
 *    under the same KMI line; and
 *  * the **system track** notifies, for an OTA the guard previously deferred,
 *    once the custom kernel has a release for the KMI that OTA needs.
 *
 * Neither track flashes or downloads anything — this is Stage 1 (notify only).
 */
object KernelTracker {
    private val TAG = KernelTracker::class.java.simpleName

    private const val DAILY_MS = 24L * 60 * 60 * 1000
    private const val WEEKLY_MS = 7L * 24 * 60 * 60 * 1000
    private const val MONTHLY_MS = 30L * 24 * 60 * 60 * 1000

    private fun frequencyMs(value: String): Long = when (value) {
        "weekly" -> WEEKLY_MS
        "monthly" -> MONTHLY_MS
        else -> DAILY_MS
    }

    /**
     * Run both tracks. Safe to call from any worker thread; swallows its own
     * errors so it can never derail the OTA check it runs alongside.
     *
     * @param force ignore the check interval (used by a manual "check now").
     */
    fun run(context: Context, force: Boolean = false) {
        try {
            runInternal(context, force)
        } catch (e: Exception) {
            Log.w(TAG, "Kernel tracking pass failed", e)
        }
    }

    private fun runInternal(context: Context, force: Boolean) {
        val prefs = Preferences(context)

        val pending = prefs.pendingIncompatibleOta
        val wantKernelTrack = prefs.kernelUpdateCheck
        val wantSystemTrack = pending != null

        if (!wantKernelTrack && !wantSystemTrack) {
            return
        }

        if (!force) {
            val elapsed = System.currentTimeMillis() - prefs.lastKernelCheckAt
            if (elapsed in 0 until frequencyMs(prefs.kernelCheckFrequency)) {
                Log.d(TAG, "Kernel check skipped; within interval")
                return
            }
        }

        val release = GithubKernel.fetchLatest(prefs.kernelRepo)
        if (release == null) {
            Log.i(TAG, "No usable kernel release found for ${prefs.kernelRepo}")
            // Still stamp the time so a transient failure does not turn every
            // periodic check into a GitHub request.
            prefs.lastKernelCheckAt = System.currentTimeMillis()
            return
        }

        prefs.lastKernelCheckAt = System.currentTimeMillis()
        prefs.latestKernelTag = release.tag

        // Prefer the root-read kernel cached by UpdaterThread over uname, which
        // SUSFS spoofs; fall back to KmiInfo.current() if nothing is cached yet.
        val current = prefs.currentKernelRelease?.let { KmiInfo.parse(it) } ?: KmiInfo.current()
        val notifications = Notifications(context)

        if (wantKernelTrack) {
            runKernelTrack(prefs, notifications, release, current)
        }
        if (pending != null) {
            runSystemTrack(prefs, notifications, release, pending)
        }
    }

    /** New custom-kernel release available, under the same KMI line. */
    private fun runKernelTrack(
        prefs: Preferences,
        notifications: Notifications,
        release: GithubKernel.Release,
        current: KmiInfo?,
    ) {
        if (current == null) {
            Log.w(TAG, "Cannot run kernel track: current kernel KMI unknown")
            return
        }

        val newer = KmiInfo.compareVersions(release.kmi, current) > 0
        val sameLine = release.kmi.sameKmiLine(current)
        Log.d(TAG, "Kernel track: latest=${release.tag} (${release.kmi.display}), " +
            "current=${current.display}, newer=$newer, sameLine=$sameLine")

        if (!newer || !sameLine) {
            return
        }
        if (prefs.kernelUpdateNotifiedTag == release.tag) {
            return
        }

        val text = buildString {
            append(release.tag)
            val note = componentNote(release)
            if (note != null) {
                append("\n\n")
                append(note)
            }
        }
        notifications.sendKmiNotification(
            Notifications.ID_KERNEL_UPDATE,
            R.string.notification_kernel_update_title,
            text,
            release.url,
        )
        prefs.kernelUpdateNotifiedTag = release.tag
    }

    /** A previously deferred OTA can now be taken: the kernel line exists. */
    private fun runSystemTrack(
        prefs: Preferences,
        notifications: Notifications,
        release: GithubKernel.Release,
        pending: Preferences.PendingOta,
    ) {
        val required = KmiInfo.parse(pending.requiredKmi)
        val matches = release.kmi.kmiKey == pending.requiredKmi ||
            release.kmi.sameKmiLine(required)
        Log.d(TAG, "System track: required=${pending.requiredKmi}, " +
            "latest=${release.kmi.display}, matches=$matches")

        if (!matches) {
            return
        }
        if (prefs.systemReadyNotifiedKmi == pending.requiredKmi) {
            return
        }

        notifications.sendKmiNotification(
            Notifications.ID_SYSTEM_READY,
            R.string.notification_system_ready_title,
            buildString {
                append(pending.version)
                append("\n\n")
                append(release.tag)
            },
            release.url,
        )
        prefs.systemReadyNotifiedKmi = pending.requiredKmi
    }

    /**
     * A short note about companion components (KernelSU, SUSFS) the release
     * mentions a version for, flagging any that look newer than what is
     * installed. Best-effort; returns `null` when there is nothing to say.
     */
    private fun componentNote(release: GithubKernel.Release): String? {
        if (release.components.isEmpty()) {
            return null
        }

        val installedKsu = detectKsuVersion()
        val parts = release.components.map { c ->
            val installed = if (c.name.contains("KernelSU", ignoreCase = true)) installedKsu else null
            if (installed != null) {
                "${c.name} ${c.version} (installed $installed)"
            } else {
                "${c.name} ${c.version}"
            }
        }
        return "Components: ${parts.joinToString("; ")}"
    }

    private fun detectKsuVersion(): String? = try {
        val result = Shell.cmd("ksud -V").exec()
        if (result.isSuccess) {
            result.out.firstOrNull()?.substringAfter(' ')?.trim()?.ifEmpty { null }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}
