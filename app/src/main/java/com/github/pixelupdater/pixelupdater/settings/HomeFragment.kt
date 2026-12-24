/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.settings

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.pixelupdater.pixelupdater.BuildConfig
import com.github.pixelupdater.pixelupdater.Notifications
import com.github.pixelupdater.pixelupdater.Permissions
import com.github.pixelupdater.pixelupdater.Preferences
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.databinding.DialogInstallBinding
import com.github.pixelupdater.pixelupdater.databinding.FragmentHomeBinding
import com.github.pixelupdater.pixelupdater.databinding.HomeRowBinding
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdateUi
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdater
import com.github.pixelupdater.pixelupdater.updater.KmiInfo
import com.github.pixelupdater.pixelupdater.updater.OtaPaths
import com.github.pixelupdater.pixelupdater.updater.UpdateEngineStatus
import com.github.pixelupdater.pixelupdater.updater.UpdaterJob
import com.github.pixelupdater.pixelupdater.updater.UpdaterService
import com.github.pixelupdater.pixelupdater.updater.UpdaterState
import com.github.pixelupdater.pixelupdater.updater.UpdaterThread
import com.github.pixelupdater.pixelupdater.view.GroupedCards
import com.github.pixelupdater.pixelupdater.view.HeaderController
import com.github.pixelupdater.pixelupdater.view.IconTone
import com.github.pixelupdater.pixelupdater.wrapper.SystemPropertiesProxy
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.PublicKey
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.security.interfaces.DSAPublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import com.github.pixelupdater.pixelupdater.view.Haptics

/**
 * Home page: the update status card, module/root state, the check row and the
 * read-only system and certificate information.
 *
 * The status card mirrors [UpdaterState], which is fed by the running
 * [com.github.pixelupdater.pixelupdater.updater.UpdaterService], so it shows the
 * same steps the notification does while a check or an install is running.
 */
class HomeFragment : Fragment() {
    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SettingsViewModel by viewModels()

    private lateinit var prefs: Preferences
    private lateinit var header: HeaderController

    private lateinit var rowAppUpdate: Row
    private lateinit var rowRevert: Row
    private lateinit var rowAndroidVersion: Row
    private lateinit var rowSystemVersion: Row
    private lateinit var rowFingerprint: Row
    private lateinit var rowBootSlot: Row
    private lateinit var rowKernel: Row
    private lateinit var rowBootloader: Row
    private lateinit var rowVbmeta: Row

    private var snackbar: Snackbar? = null

    /** Colours and icon the status card is painted with right now. */
    private var hero: Pair<HeroTone, Int>? = null

    /**
     * True when update_engine reports an installed update that is only waiting
     * for the reboot. Read from the engine (not from a stored flag) so a manual
     * reboot or a revert clears it without the page having to guess.
     */
    private var pendingReboot = false

    /** Last vbmeta probe, kept so a changed setting repaints the row at once. */
    private var lastVbmetaStatus: SettingsViewModel.VbmetaStatus? = null
    private var engineQueryRunning = false

    /** What the last install actually did; drives the success/failure card. */
    private var installOutcome: UpdaterState.InstallOutcome? = null

    private var pendingAction: UpdaterThread.Action = UpdaterThread.Action.CHECK

    private val settleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val settleRunnable = Runnable { settleHeader() }

    private val requestPermissionRequired =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.all { it.key !in Permissions.REQUIRED || it.value }) {
                performAction()
            } else {
                startActivity(Permissions.getAppInfoIntent(requireContext()))
            }
        }

    private inner class Row(val binding: HomeRowBinding) {
        val card: MaterialCardView get() = binding.rowCard

        var title: CharSequence
            get() = binding.rowTitle.text
            set(value) {
                binding.rowTitle.text = value
            }

        var summary: CharSequence?
            get() = binding.rowSummary.text
            set(value) {
                binding.rowSummary.text = value
                binding.rowSummary.visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
            }

        fun icon(resId: Int) {
            binding.rowIcon.setImageResource(resId)
        }

        fun action(@StringRes textRes: Int, onClick: () -> Unit) {
            binding.rowAction.apply {
                setText(textRes)
                visibility = View.VISIBLE
                setOnClickListener {
                    Haptics.light(it)
                    onClick()
                }
            }
        }

        fun hideAction() {
            binding.rowAction.visibility = View.GONE
        }

        fun onClick(listener: () -> Unit) {
            card.isClickable = true
            card.isFocusable = true
            card.setOnClickListener {
                Haptics.light(it)
                listener()
            }
        }

        /**
         * Greys the row out and stops it from firing: the service ignores a new
         * request while a thread is already running, so a tap would do nothing.
         */
        fun setEnabled(enabled: Boolean) {
            card.isEnabled = enabled
            card.isClickable = enabled
            binding.rowAction.isEnabled = enabled
            card.alpha = if (enabled) 1f else DISABLED_ALPHA
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        prefs = Preferences(requireContext())

        binding.homeScroll.updatePadding(
            top = resources.getDimensionPixelSize(R.dimen.header_list_top_padding),
        )

        header = HeaderController(requireActivity(), hasLargeTitle = true)
        header.bind(getString(R.string.app_name))

        binding.homeScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            header.onScrolled(scrollY, binding.homeBigTitle)
            settleHandler.removeCallbacks(settleRunnable)
            settleHandler.postDelayed(settleRunnable, SNAP_DELAY_MS)
        }

        setUpRows()
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        // All three pages stay resumed while the activity is up, so only the one
        // on screen may run its probes.
        if (!isHidden) {
            refreshOnShow()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            refreshOnShow()
        } else {
            // It belongs to this page and would cover the content of the others.
            snackbar?.dismiss()
            snackbar = null
        }
    }

    /** Everything the page re-reads each time it comes back on screen. */
    private fun refreshOnShow() {
        if (_binding == null) {
            return
        }

        refreshAll()
        updateKernelRow()
        refreshEngineRebootState()
        viewModel.refreshBootloaderStatus()
        // Repaint from the last probe first: the settings switches may have been
        // flipped while this page was away, and the row has to state the new
        // plan for the next OTA before the fresh probe lands.
        updateVbmeta(lastVbmetaStatus)
        if (prefs.hasRoot) {
            viewModel.refreshVbmetaStatus()
        }

        // The page can come back at the scroll offset it was left at; put the two
        // titles in the state that offset implies before the next scroll.
        binding.homeScroll.post {
            if (_binding == null) {
                return@post
            }
            header.onScrolled(binding.homeScroll.scrollY, binding.homeBigTitle)
        }
    }

    override fun onDestroyView() {
        settleHandler.removeCallbacks(settleRunnable)
        snackbar = null
        hero = null
        _binding = null
        super.onDestroyView()
    }

    private fun setUpRows() {
        rowAppUpdate = addRow(binding.checkRows, R.drawable.ic_app_update, IconTone.PRIMARY)
        rowAppUpdate.title = getString(R.string.app_update_name)
        rowAppUpdate.onClick { AppUpdateUi.perform(this) }

        rowRevert = addRow(binding.checkRows, R.drawable.ic_revert_completed, IconTone.TERTIARY)
        rowRevert.title = getString(R.string.pref_revert_completed_name)
        rowRevert.summary = getString(R.string.pref_revert_completed_desc)
        rowRevert.onClick {
            pendingAction = UpdaterThread.Action.REVERT
            performAction()
        }

        rowAndroidVersion = addRow(binding.systemRows, R.drawable.ic_android_version)
        rowAndroidVersion.title = getString(R.string.pref_android_version_name)
        rowAndroidVersion.summary = android.os.Build.VERSION.RELEASE

        rowSystemVersion = addRow(binding.systemRows, R.drawable.ic_version)
        rowSystemVersion.title = getString(R.string.pref_system_version_name)
        rowSystemVersion.summary = android.os.Build.DISPLAY

        rowFingerprint = addRow(binding.systemRows, R.drawable.ic_fingerprint)
        rowFingerprint.title = getString(R.string.pref_fingerprint_name)
        rowFingerprint.summary = android.os.Build.FINGERPRINT

        rowBootSlot = addRow(binding.systemRows, R.drawable.ic_boot_slot)
        rowBootSlot.title = getString(R.string.pref_boot_slot_name)
        rowBootSlot.summary = SystemPropertiesProxy.get("ro.boot.slot_suffix")
            .removePrefix("_").uppercase()

        rowKernel = addRow(binding.systemRows, R.drawable.ic_version)
        rowKernel.title = getString(R.string.home_kernel_status_name)
        updateKernelRow()

        rowBootloader = addRow(binding.systemRows, R.drawable.ic_bootloader_status)
        rowBootloader.title = getString(R.string.pref_bootloader_status_name)

        rowVbmeta = addRow(binding.systemRows, R.drawable.ic_vbmeta_status)
        rowVbmeta.title = getString(R.string.pref_vbmeta_status_name)
        // Without root the state cannot be read, so show "Unknown" rather than
        // an empty row.
        updateVbmeta(null)

        updateAppRow(AppUpdater.state.value)
        AppUpdater.checkOnce(requireContext())

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppUpdater.state.collect { updateAppRow(it) }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdaterState.installOutcome.collect { outcome ->
                    installOutcome = outcome
                    refreshStatus()
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdaterState.running.collect { running ->
                    refreshStatus()
                    if (running == null) {
                        // A finished install leaves the engine in "needs reboot";
                        // ask it once the job is gone.
                        refreshEngineRebootState()
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.certs.collect { addCertRows(it) }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.bootloaderStatus.collect { it?.let(::updateBootloader) }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.vbmetaStatus.collect { it?.let(::updateVbmeta) }
            }
        }
    }

    /** The row about the app itself is only there when it has something to say. */
    private fun updateAppRow(state: AppUpdater.State) {
        rowAppUpdate.summary = AppUpdateUi.summary(requireContext(), state)

        val visibility = if (AppUpdateUi.isWorthShowing(state)) View.VISIBLE else View.GONE
        if (rowAppUpdate.card.visibility != visibility) {
            rowAppUpdate.card.visibility = visibility
            applyGroupShape(binding.checkRows)
        }
    }

    /**
     * The kernel row: the running kernel's version/KMI, plus a note when an
     * OTA was deferred for incompatibility or a newer kernel release is out
     * for the current KMI line. All read locally; no network here.
     */
    private fun updateKernelRow() {
        if (!::rowKernel.isInitialized) {
            return
        }

        // Prefer the root-read kernel cached by UpdaterThread over uname, which
        // SUSFS spoofs; fall back to KmiInfo.current() if nothing is cached yet.
        val current = prefs.currentKernelRelease?.let { KmiInfo.parse(it) } ?: KmiInfo.current()
        val base = current?.display ?: getString(R.string.home_kernel_status_unknown)

        val pending = prefs.pendingIncompatibleOta
        val latest = prefs.latestKernelTag?.let { KmiInfo.parse(it) }
        val updateOut = current != null && latest != null &&
            KmiInfo.compareVersions(latest, current) > 0 && latest.sameKmiLine(current)

        val extra = when {
            pending != null -> getString(R.string.home_kernel_deferred, pending.requiredKmi)
            updateOut -> getString(R.string.home_kernel_update_available, prefs.latestKernelTag)
            else -> null
        }

        rowKernel.summary = if (extra != null) "$base\n$extra" else base

        // Offer an in-place kernel update only when a newer, same-KMI-line
        // release is available (and the guard toggle is on).
        if (updateOut && prefs.kmiGuard) {
            rowKernel.action(R.string.home_action_update_kernel) { confirmUpdateKernel() }
        } else {
            rowKernel.hideAction()
        }
    }

    private fun confirmUpdateKernel() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_update_kernel_dialog_title)
            .setMessage(getString(R.string.home_update_kernel_dialog_message, prefs.latestKernelTag ?: ""))
            .setNegativeButton(R.string.home_cancel_dialog_keep, null)
            .setPositiveButton(R.string.home_action_update_kernel) { _, _ ->
                pendingAction = UpdaterThread.Action.UPDATE_KERNEL
                performAction()
            }
            .show()
    }

    private fun addRow(
        container: LinearLayout,
        iconRes: Int,
        tone: IconTone = IconTone.SECONDARY,
    ): Row {
        val rowBinding = HomeRowBinding.inflate(layoutInflater, container, false)

        // Every row reacts to touch with the card-shaped ripple, not just the
        // rows that actually do something when tapped.
        rowBinding.rowCard.isClickable = true
        rowBinding.rowCard.isFocusable = true

        tone.applyTo(rowBinding.rowIcon)
        container.addView(rowBinding.root)
        applyGroupShape(container)
        return Row(rowBinding).also { it.icon(iconRes) }
    }

    /**
     * Gives the rows of one section the grouped-card shape, with the 2dp margin
     * between them showing the window background.
     */
    private fun applyGroupShape(container: LinearLayout) {
        val density = resources.displayMetrics.density
        val cards = (0 until container.childCount)
            .mapNotNull { container.getChildAt(it) as? MaterialCardView }
            .filter { it.visibility == View.VISIBLE }

        for ((i, card) in cards.withIndex()) {
            card.shapeAppearanceModel =
                GroupedCards.shape(density, isFirst = i == 0, isLast = i == cards.lastIndex)
        }
    }

    private fun refreshAll() {
        refreshStatus()
        refreshSnackbar()
    }

    private fun settleHeader() {
        val scroll = binding.homeScroll
        val content = scroll.getChildAt(0) ?: return
        val maxScroll = (content.height - scroll.height).coerceAtLeast(0)
        header.settle(scroll.scrollY, maxScroll) { delta ->
            scroll.smoothScrollTo(0, (scroll.scrollY + delta).coerceIn(0, maxScroll))
        }
    }

    /**
     * Material's wavy linear indicator: the wave is a spec field, not a style-only
     * switch. Determinate runs get the wave; indeterminate ones stay flat.
     * [LinearProgressIndicator.setWaveSpeed] also starts/stops the phase animator.
     */
    private fun applyWave(progress: LinearProgressIndicator, wavy: Boolean) {
        val density = resources.displayMetrics.density
        if (wavy) {
            progress.waveAmplitude = (WAVE_AMPLITUDE_DP * density).toInt()
            progress.waveSpeed = (WAVE_SPEED_DP * density).toInt()
        } else {
            progress.waveSpeed = 0
            progress.waveAmplitude = 0
        }
    }

    /** Repaints the status card: container, badge, texts, progress and button. */
    private fun paintHero(tone: HeroTone, @DrawableRes icon: Int) {
        if (hero == tone to icon) {
            return
        }
        hero = tone to icon

        val container = MaterialColors.getColor(binding.root, tone.container)
        val onContainer = MaterialColors.getColor(binding.root, tone.onContainer)
        val accent = MaterialColors.getColor(binding.root, tone.accent)
        val onAccent = MaterialColors.getColor(binding.root, tone.onAccent)

        binding.statusCard.setCardBackgroundColor(container)
        binding.statusBadge.imageTintList = ColorStateList.valueOf(accent)
        binding.statusIcon.setImageResource(icon)
        binding.statusIcon.imageTintList = ColorStateList.valueOf(onAccent)
        binding.statusTitle.setTextColor(onContainer)
        binding.statusSummary.setTextColor(onContainer)
        binding.statusLoading.setIndicatorColor(accent)
        binding.statusProgress.setIndicatorColor(accent)
        binding.statusProgress.trackColor =
            ColorUtils.setAlphaComponent(onContainer, TRACK_ALPHA)
        binding.statusAction.backgroundTintList = ColorStateList.valueOf(accent)
        binding.statusAction.setTextColor(onAccent)
    }

    /** Swaps the badge for the morphing loading indicator during a check. */
    private fun showHeroLoading(loading: Boolean) {
        binding.statusLoading.visibility = if (loading) View.VISIBLE else View.GONE
        binding.statusBadge.visibility = if (loading) View.GONE else View.VISIBLE
        binding.statusIcon.visibility = if (loading) View.GONE else View.VISIBLE
    }

    private fun showCheckAction() {
        showStatusAction(R.string.pref_check_for_updates_name) {
            pendingAction = UpdaterThread.Action.CHECK
            performAction()
        }
    }

    private fun refreshStatus() {
        val running = UpdaterState.running.value

        // Taps are dropped by the service while something is running (it only
        // starts a thread when none is active), so grey the row out instead.
        rowRevert.setEnabled(running == null)

        val checking = running?.action == UpdaterThread.Action.CHECK
        showHeroLoading(checking)

        // Results from an earlier run are not shown: the page opens on "not
        // checked" and only reflects a check that happened since this process
        // started.
        val checkedNow = prefs.lastCheckAt >= UpdaterState.sessionStartedAt
        val newVersion = if (checkedNow) UpdaterThread.cachedUpdateVersion(prefs) else null
        val statusAction = binding.statusAction
        val progress = binding.statusProgress
        val summary = binding.statusSummary

        if (running != null) {
            paintHero(HeroTone.NORMAL, R.drawable.ic_check_for_updates)
            binding.statusTitle.text = when (running.action) {
                UpdaterThread.Action.CHECK -> getString(R.string.home_status_checking_title)
                else -> getString(progressLabel(running.type))
            }
            summary.visibility = View.GONE

            // A check has no known length and already shows the loading indicator.
            progress.visibility = if (checking) View.GONE else View.VISIBLE
            if (running.max > 0) {
                progress.isIndeterminate = false
                // A run with a known total shows the wavy "worm" for the done part.
                applyWave(progress, wavy = true)
                progress.max = running.max
                progress.setProgressCompat(running.current, true)
            } else {
                applyWave(progress, wavy = false)
                progress.isIndeterminate = true
            }

            // An install can still be stopped; a check runs to the end on its
            // own, so it gets no button.
            if (running.action == UpdaterThread.Action.INSTALL) {
                showStatusAction(R.string.home_action_cancel) { confirmCancelInstall() }
            } else {
                statusAction.visibility = View.GONE
            }
            return
        }

        progress.visibility = View.GONE

        val outcome = installOutcome

        when {
            // Installed and waiting for the reboot: say what actually happened
            // instead of only "reboot now".
            pendingReboot || outcome?.otaOk == true -> {
                paintHero(HeroTone.DONE, R.drawable.ic_automatic_reboot)
                binding.statusTitle.text = getString(R.string.home_status_reboot_title)
                summary.text = installedSummary()
                summary.visibility = View.VISIBLE
                showStatusAction(R.string.home_action_reboot) { rebootNow() }
            }

            outcome?.otaOk == false -> {
                paintHero(HeroTone.ERROR, R.drawable.ic_close)
                binding.statusTitle.text = getString(R.string.home_status_install_failed_title)
                summary.text = getString(R.string.home_status_install_failed)
                summary.visibility = View.VISIBLE
                showCheckAction()
            }

            newVersion != null -> {
                paintHero(HeroTone.NORMAL, R.drawable.ic_check_for_updates)
                binding.statusTitle.text = getString(R.string.home_status_update_title)
                summary.text = getString(R.string.home_status_update_summary)
                summary.visibility = View.VISIBLE
                showStatusAction(R.string.home_action_install) { showInstallDialog() }
            }

            checkedNow -> {
                paintHero(HeroTone.NORMAL, R.drawable.ic_check)
                binding.statusTitle.text = getString(R.string.pref_status_up_to_date)
                summary.text = getString(R.string.home_status_up_to_date_summary)
                summary.visibility = View.VISIBLE
                showCheckAction()
            }

            else -> {
                paintHero(HeroTone.NORMAL, R.drawable.ic_check_for_updates)
                binding.statusTitle.text = getString(R.string.home_status_idle_title)
                summary.text = getString(R.string.home_status_idle_summary)
                summary.visibility = View.VISIBLE
                showCheckAction()
            }
        }
    }

    /** Lines under "installed": the OTA result and, if any, the Magisk result. */
    private fun installedSummary(): CharSequence {
        val outcome = installOutcome
        return buildString {
            append(getString(R.string.home_status_ota_ok))

            when (outcome?.magiskOk) {
                true -> {
                    append('\n')
                    append(getString(R.string.home_status_magisk_ok))
                }
                false -> {
                    append('\n')
                    append(getString(R.string.home_status_magisk_failed))
                }
                null -> {}
            }

            outcome?.detail?.takeIf { it.isNotBlank() }?.let {
                append('\n')
                append(it)
            }
        }
    }

    private fun showStatusAction(@StringRes label: Int, onClick: () -> Unit) {
        val action = binding.statusAction
        action.setText(label)
        action.visibility = View.VISIBLE
        action.setOnClickListener {
            Haptics.light(it)
            onClick()
        }
    }

    /**
     * Reads update_engine off the main thread: the binder call waits for the
     * first status callback, which blocks for a moment.
     */
    private fun refreshEngineRebootState() {
        if (engineQueryRunning) {
            return
        }
        engineQueryRunning = true

        lifecycleScope.launch {
            val status = withContext(Dispatchers.IO) { UpdaterThread.currentEngineStatusSafe() }
            engineQueryRunning = false

            if (_binding == null) {
                return@launch
            }

            val needsReboot = status == UpdateEngineStatus.UPDATED_NEED_REBOOT
            if (needsReboot != pendingReboot) {
                pendingReboot = needsReboot
                refreshStatus()
            }
        }
    }

    private fun confirmCancelInstall() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_cancel_dialog_title)
            .setMessage(R.string.home_cancel_dialog_message)
            .setNegativeButton(R.string.home_cancel_dialog_keep, null)
            .setPositiveButton(R.string.home_cancel_dialog_confirm) { _, _ ->
                val context = requireContext()
                context.startService(UpdaterService.createCancelIntent(context))
            }
            .show()
    }

    private fun rebootNow() {
        val context = requireContext()
        context.startService(UpdaterService.createRebootIntent(context))
    }

    @StringRes
    private fun progressLabel(type: UpdaterThread.ProgressType?): Int = when (type) {
        UpdaterThread.ProgressType.CHECK -> R.string.notification_state_check
        UpdaterThread.ProgressType.UPDATE -> R.string.notification_state_install
        UpdaterThread.ProgressType.VERIFY -> R.string.notification_state_verify
        UpdaterThread.ProgressType.FINALIZE -> R.string.notification_state_finalize
        else -> R.string.notification_state_init
    }

    private fun showInstallDialog() {
        val newVersion = UpdaterThread.cachedUpdateVersion(prefs) ?: return
        val current = android.os.Build.DISPLAY

        val content = DialogInstallBinding.inflate(layoutInflater)
        content.installCurrentLabel.setText(R.string.home_install_dialog_current)
        content.installCurrentValue.text = current
        content.installNewLabel.setText(R.string.home_install_dialog_new)
        content.installNewValue.text = newVersion

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_install_dialog_title)
            .setView(content.root)
            .setNegativeButton(R.string.dialog_action_cancel, null)
            .setPositiveButton(R.string.dialog_action_ok) { _, _ ->
                pendingAction = UpdaterThread.Action.INSTALL
                performAction()
            }
            .show()
    }

    private fun updateBootloader(status: SettingsViewModel.BootloaderStatus) {
        rowBootloader.summary = buildString {
            when (status) {
                is SettingsViewModel.BootloaderStatus.Success -> {
                    append(
                        getString(
                            if (status.unlocked) R.string.pref_bootloader_status_unlocked
                            else R.string.pref_bootloader_status_locked
                        )
                    )
                    append('\n')
                    append(
                        getString(
                            if (status.allowedByCarrier) R.string.pref_bootloader_status_oemlock_carrier_allowed
                            else R.string.pref_bootloader_status_oemlock_carrier_blocked
                        )
                    )
                    append('\n')
                    append(
                        getString(
                            if (status.allowedByUser) R.string.pref_bootloader_status_oemlock_user_allowed
                            else R.string.pref_bootloader_status_oemlock_user_blocked
                        )
                    )
                }
                is SettingsViewModel.BootloaderStatus.Failure -> {
                    append(getString(R.string.pref_bootloader_status_unknown))
                    append('\n')
                    append(status.errorMsg)
                }
            }
        }
    }

    private fun updateVbmeta(status: SettingsViewModel.VbmetaStatus?) {
        lastVbmetaStatus = status
        val patch = (status as? SettingsViewModel.VbmetaStatus.Success)?.patch
        val now = when (patch) {
            SettingsViewModel.VbmetaStatus.PatchState.Enabled ->
                getString(R.string.pref_vbmeta_status_enabled)
            SettingsViewModel.VbmetaStatus.PatchState.VerityDisabled ->
                getString(R.string.pref_vbmeta_status_verity_disabled)
            SettingsViewModel.VbmetaStatus.PatchState.VerificationDisabled ->
                getString(R.string.pref_vbmeta_status_verification_disabled)
            SettingsViewModel.VbmetaStatus.PatchState.Disabled ->
                getString(R.string.pref_vbmeta_status_disabled)
            null -> getString(R.string.pref_vbmeta_status_unknown)
        }

        // The second line follows the setting: it says what the next OTA will
        // do to verity, and turns red when that does not match the current state.
        // Without root nothing gets patched, so the line falls back to the
        // default "will be enabled" wording instead of following the switch.
        val expected = if (!prefs.hasRoot) {
            SettingsViewModel.VbmetaStatus.PatchState.Enabled
        } else if (prefs.vbmetaPatch) {
            if (prefs.verityOnly) SettingsViewModel.VbmetaStatus.PatchState.VerityDisabled
            else SettingsViewModel.VbmetaStatus.PatchState.Disabled
        } else {
            SettingsViewModel.VbmetaStatus.PatchState.Enabled
        }
        val afterRes = when (expected) {
            SettingsViewModel.VbmetaStatus.PatchState.VerityDisabled ->
                R.string.pref_vbmeta_ota_status_verity_disabled
            SettingsViewModel.VbmetaStatus.PatchState.Disabled ->
                R.string.pref_vbmeta_ota_status_disabled
            else -> R.string.pref_vbmeta_ota_status_enabled
        }

        val text = SpannableStringBuilder(now)
        (status as? SettingsViewModel.VbmetaStatus.Failure)?.let {
            text.append('\n')
            text.append(it.errorMsg)
        }
        text.append('\n')
        // No red on this line: it only says what the next OTA will do. A red
        // warning here fired whenever the vbmeta probe returned nothing (for
        // example without root), which read as an error about the device.
        text.append(getString(afterRes))

        rowVbmeta.summary = text
    }

    private fun addCertRows(certs: List<X509Certificate>) {
        val container = binding.certRows
        container.removeAllViews()

        if (certs.isEmpty()) {
            val row = addRow(container, R.drawable.ic_no_certificates, IconTone.TERTIARY)
            row.title = getString(R.string.pref_no_certificates_name)
            row.summary = getString(R.string.pref_no_certificates_desc, OtaPaths.OTACERTS_ZIP)
            row.card.isClickable = false
            return
        }

        for ((i, cert) in certs.withIndex()) {
            val row = addRow(container, R.drawable.ic_vbmeta_status, IconTone.TERTIARY)
            row.title = getString(R.string.pref_certificate_name, (i + 1).toString())
            row.summary = buildString {
                append(getString(R.string.pref_certificate_desc_subject, cert.subjectDN.toString()))
                append('\n')
                append(getString(R.string.pref_certificate_desc_serial, cert.serialNumber.toString(16)))
                append('\n')
                append(getString(R.string.pref_certificate_desc_type, cert.typeName))
            }
            row.card.isClickable = false
        }
    }

    private fun colored(@StringRes textRes: Int, error: Boolean): SpannableStringBuilder {
        val spannable = SpannableStringBuilder(getString(textRes))
        @ColorInt
        val color = MaterialColors.getColor(
            binding.root,
            if (error) androidx.appcompat.R.attr.colorError
            else com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        spannable.setSpan(ForegroundColorSpan(color), 0, spannable.length, 0)
        return spannable
    }

    private fun refreshSnackbar() {
        val context = requireContext()
        if (!Permissions.haveRequired(context) || !Notifications.areEnabled(context)) {
            snackbar?.dismiss()
            snackbar = Snackbar.make(
                binding.root,
                R.string.snackbar_notifications_disabled,
                Snackbar.LENGTH_INDEFINITE,
            ).apply {
                // Above the navigation bar instead of on top of it.
                requireActivity().findViewById<View>(R.id.bottom_nav)?.let { setAnchorView(it) }
                setAction(R.string.snackbar_action_enable) { openNotificationSettings() }
                show()
            }
        } else {
            snackbar?.dismiss()
            snackbar = null
        }
    }

    private fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
        }
        startActivity(intent)
    }

    private fun performAction() {
        // Nothing can start while a run is active.
        if (UpdaterState.running.value != null) {
            return
        }

        val context = requireContext()

        if (Permissions.haveRequired(context)) {
            if (Notifications.areEnabled(context)) {
                if (pendingAction == UpdaterThread.Action.INSTALL) {
                    // The job only carries the action, so the version to install has
                    // to be stored here; otherwise the thread cannot resolve it.
                    UpdaterThread.cachedUpdateVersion(prefs)?.let { prefs.targetOta = it }
                }
                UpdaterJob.scheduleImmediate(context, pendingAction)
                refreshSnackbar()
            } else {
                openNotificationSettings()
            }
        } else {
            requestPermissionRequired.launch(Permissions.REQUIRED)
        }
    }

    private val Certificate.typeName: String
        get() = buildString {
            append(type)
            append(' ')
            append(publicKey.algorithm)
            val keyLength = publicKey.keyLength
            if (keyLength >= 0) {
                append(' ')
                append(keyLength)
            }
        }

    private val PublicKey.keyLength: Int
        get() {
            when (this) {
                is RSAPublicKey -> return modulus.bitLength()
                is ECPublicKey -> params?.order?.bitLength()?.let { return it }
                is DSAPublicKey -> return if (params != null) {
                    params.p.bitLength()
                } else {
                    y.bitLength()
                }
            }
            return -1
        }

    /** Colour roles of the status card, one set per kind of state. */
    private enum class HeroTone(
        @param:AttrRes val container: Int,
        @param:AttrRes val onContainer: Int,
        @param:AttrRes val accent: Int,
        @param:AttrRes val onAccent: Int,
    ) {
        NORMAL(
            com.google.android.material.R.attr.colorPrimaryContainer,
            com.google.android.material.R.attr.colorOnPrimaryContainer,
            androidx.appcompat.R.attr.colorPrimary,
            com.google.android.material.R.attr.colorOnPrimary,
        ),
        DONE(
            com.google.android.material.R.attr.colorTertiaryContainer,
            com.google.android.material.R.attr.colorOnTertiaryContainer,
            com.google.android.material.R.attr.colorTertiary,
            com.google.android.material.R.attr.colorOnTertiary,
        ),
        ERROR(
            com.google.android.material.R.attr.colorErrorContainer,
            com.google.android.material.R.attr.colorOnErrorContainer,
            androidx.appcompat.R.attr.colorError,
            com.google.android.material.R.attr.colorOnError,
        ),
    }

    companion object {

        private const val SNAP_DELAY_MS = 120L
        private const val TRACK_ALPHA = 0x33
        private const val DISABLED_ALPHA = 0.38f
        private const val WAVE_AMPLITUDE_DP = 3f
        private const val WAVE_SPEED_DP = 40f
    }
}
