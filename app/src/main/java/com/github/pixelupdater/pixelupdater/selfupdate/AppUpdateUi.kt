/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.selfupdate

import android.content.Context
import androidx.fragment.app.Fragment
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdater.State
import com.github.pixelupdater.pixelupdater.updater.UpdaterService
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** What the home and settings pages show for [AppUpdater] and do on a tap. */
object AppUpdateUi {
    fun summary(context: Context, state: State): String = when (state) {
        State.Idle -> context.getString(R.string.app_update_idle)
        State.Checking -> context.getString(R.string.app_update_checking)
        State.UpToDate -> context.getString(R.string.app_update_up_to_date)
        is State.Available ->
            context.getString(R.string.app_update_available, state.release.version)
        is State.Downloading ->
            context.getString(R.string.app_update_downloading, state.release.version, state.percent)
        is State.Installing ->
            context.getString(R.string.app_update_installing, state.release.version)
        is State.Installed -> context.getString(R.string.app_update_installed, state.version)
        is State.Failed -> context.getString(
            if (state.release != null) R.string.app_update_install_failed
            else R.string.app_update_check_failed
        )
    }

    /** The home page only mentions the app itself when there is something to do. */
    fun isWorthShowing(state: State): Boolean = when (state) {
        State.Idle, State.Checking, State.UpToDate -> false
        is State.Failed -> state.release != null
        else -> true
    }

    fun perform(fragment: Fragment) {
        val context = fragment.requireContext()

        when (val state = AppUpdater.state.value) {
            is State.Available -> AppUpdater.installNow(context, state.release)
            is State.Installed -> confirmReboot(context)
            is State.Checking, is State.Downloading, is State.Installing -> Unit
            is State.Failed -> {
                // Retry the step that failed.
                val release = state.release
                if (release != null) {
                    AppUpdater.installNow(context, release)
                } else {
                    AppUpdater.checkNow(context)
                }
            }
            State.Idle, State.UpToDate -> AppUpdater.checkNow(context)
        }
    }

    private fun confirmReboot(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.app_update_reboot_title)
            .setMessage(R.string.app_update_reboot_message)
            .setNegativeButton(R.string.dialog_action_cancel, null)
            .setPositiveButton(R.string.home_action_reboot) { _, _ ->
                context.startService(UpdaterService.createRebootIntent(context))
            }
            .show()
    }
}
