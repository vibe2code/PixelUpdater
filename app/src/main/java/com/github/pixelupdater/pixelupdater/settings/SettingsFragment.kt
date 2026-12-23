/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-FileCopyrightText: 2022-2023 Andrew Gunnerson
 * SPDX-FileContributor: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 * Based on BCR code.
 */

package com.github.pixelupdater.pixelupdater.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import com.github.pixelupdater.pixelupdater.AppLocale
import com.github.pixelupdater.pixelupdater.BuildConfig
import com.github.pixelupdater.pixelupdater.LogLocation
import com.github.pixelupdater.pixelupdater.Notifications
import com.github.pixelupdater.pixelupdater.Permissions
import com.github.pixelupdater.pixelupdater.Preferences
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.dialog.OtaUrlDialogFragment
import com.github.pixelupdater.pixelupdater.updater.UpdaterJob
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdateUi
import com.github.pixelupdater.pixelupdater.selfupdate.AppUpdater
import com.github.pixelupdater.pixelupdater.updater.UpdaterThread
import com.github.pixelupdater.pixelupdater.view.CardShapePreferenceGroupAdapter
import com.github.pixelupdater.pixelupdater.view.GroupedPreferenceDecoration
import com.github.pixelupdater.pixelupdater.view.StatusRowPreference
import com.github.pixelupdater.pixelupdater.view.HeaderController
import com.github.pixelupdater.pixelupdater.view.PreferenceDropdown
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.github.pixelupdater.pixelupdater.view.Haptics

/**
 * Settings page: everything that is not part of the home page, with the version
 * row last.
 */
class SettingsFragment : PreferenceFragmentCompat(), Preference.OnPreferenceClickListener,
    SharedPreferences.OnSharedPreferenceChangeListener,
    Preference.OnPreferenceChangeListener {
    private val viewModel: SettingsViewModel by viewModels()

    private lateinit var prefs: Preferences
    private lateinit var prefVersion: Preference
    private lateinit var prefAppUpdate: Preference
    private lateinit var prefOpenLogDir: Preference
    private lateinit var prefOtaUrl: Preference
    private lateinit var prefOtaLocalFile: Preference
    private lateinit var prefModuleRow: StatusRowPreference
    private lateinit var prefMagiskRow: StatusRowPreference

    /** Last detection, kept so a settings toggle can repaint the rows at once. */
    private var lastModule: Pair<String, String>? = null
    private var lastMagisk = MagiskState(false, null)
    private var lastRootGranted = false
    private lateinit var prefMagiskPatch: SwitchPreferenceCompat
    private lateinit var prefVbmetaPatch: SwitchPreferenceCompat
    private lateinit var prefAutomaticReboot: SwitchPreferenceCompat
    private lateinit var prefLanguage: ListPreference
    private lateinit var prefVerityOnly: SwitchPreferenceCompat

    /** True when the running slot's vbmeta is untouched (flags == 0). */
    private var vbmetaBlocked = false
    private lateinit var prefCreateSupportFile: Preference

    private lateinit var scheduledAction: UpdaterThread.Action

    private val requestPermissionRequired =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.all { it.key !in Permissions.REQUIRED || it.value }) {
                performAction()
            } else {
                startActivity(Permissions.getAppInfoIntent(requireContext()))
            }
        }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let {
            createSupportFile(it)
        }
    }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            // Clear the cache so that the check picks up the newly chosen file.
            prefs.otaCache = ""
            prefs.otaLocalUri = uri.toString()
            prefs.otaUrl = null
            refreshOtaLocalFile()
            refreshOtaUrl()
        }
    }

    override fun onCreateRecyclerView(
        inflater: LayoutInflater,
        parent: ViewGroup,
        savedInstanceState: Bundle?
    ): RecyclerView {
        val view = super.onCreateRecyclerView(inflater, parent, savedInstanceState)

        view.clipToPadding = false

        // No add/remove animations: the default animator fades and slides every
        // row in as the page appears, which reads as the list "unfolding" when
        // you open this page. The page should just be there.
        view.itemAnimator = null

        // The list style cannot be relied on here (the list is inflated with the
        // activity theme, not with the preference theme overlay), so pin the top
        // padding explicitly: this page has no big title row.
        view.updatePadding(
            top = view.resources.getDimensionPixelSize(R.dimen.header_list_top_padding),
        )

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )

            v.updatePadding(
                bottom = insets.bottom,
                left = insets.left,
                right = insets.right,
            )

            WindowInsetsCompat.CONSUMED
        }

        return view
    }

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> =
        CardShapePreferenceGroupAdapter(preferenceScreen, cardDecoration)

    /**
     * Shared with [CardShapePreferenceGroupAdapter], which needs the same geometry
     * to shape each row's ripple like its card.
     */
    private val cardDecoration by lazy { GroupedPreferenceDecoration(this) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        listView.addItemDecoration(cardDecoration)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_settings, rootKey)

        val context = requireContext()

        prefs = Preferences(context)

        prefVersion = findPreference(Preferences.PREF_VERSION)!!
        prefVersion.onPreferenceClickListener = this

        prefAppUpdate = findPreference(Preferences.PREF_APP_UPDATE)!!
        prefAppUpdate.onPreferenceClickListener = this

        prefOpenLogDir = findPreference(Preferences.PREF_OPEN_LOG_DIR)!!
        prefOpenLogDir.onPreferenceClickListener = this

        prefOtaUrl = findPreference(Preferences.PREF_OTA_URL)!!
        prefOtaUrl.onPreferenceClickListener = this

        prefOtaLocalFile = findPreference(Preferences.PREF_OTA_LOCAL_FILE)!!
        prefOtaLocalFile.onPreferenceClickListener = this

        prefModuleRow = findPreference(Preferences.PREF_ROOT_MODULE_ROW)!!
        prefMagiskRow = findPreference(Preferences.PREF_ROOT_MAGISK_ROW)!!
        prefMagiskRow.actionLabel = getString(R.string.home_action_check)
        prefMagiskRow.onAction = { checkRootAndMagisk() }

        prefMagiskPatch = findPreference(Preferences.PREF_MAGISK_PATCH)!!

        prefVbmetaPatch = findPreference(Preferences.PREF_VBMETA_PATCH)!!
        prefVbmetaPatch.onPreferenceChangeListener = this

        prefAutomaticReboot = findPreference(Preferences.PREF_AUTOMATIC_REBOOT)!!

        prefVerityOnly = findPreference(Preferences.PREF_VERITY_ONLY)!!
        prefVerityOnly.onPreferenceChangeListener = this

        prefCreateSupportFile = findPreference(Preferences.PREF_CREATE_SUPPORT_FILE)!!
        prefCreateSupportFile.onPreferenceClickListener = this

        prefLanguage = findPreference<ListPreference>(Preferences.PREF_LANGUAGE)!!
        prefLanguage.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
            val value = AppLocale.sanitize(newValue as? String)

            // Persist first: the activity is recreated below and reads it back.
            prefs.language = value
            AppLocale.apply(requireContext(), value)

            // The locale is applied in attachBaseContext, so the already
            // inflated views have to be thrown away. Recreating is what reads
            // as a flash: kill the window animation so the activity swaps in
            // place instead of fading/sliding, and post it so the dialog's own
            // dismiss animation is not cut off mid-way.
            view?.post {
                val activity = activity ?: return@post

                activity.overridePendingTransition(
                    R.anim.locale_switch_in,
                    R.anim.locale_switch_out,
                )
                activity.recreate()
            }

            true
        }

        refreshOtaUrl()
        refreshOtaLocalFile()
        refreshVersion()

        // Fill the rows from the last detection before the page is drawn: the
        // probe below goes through a root shell and lands a few frames later,
        // and a row that only then gains its summary lines makes the whole list
        // jump on open.
        showCachedRootStatus()

        // Both of the checks below go through a root shell, and starting that
        // shell blocks until su answers. Running them here would hold the whole
        // page back by that time, so they run off the main thread instead and
        // the page is on screen immediately.
        lifecycleScope.launch {
            val appContext = requireContext().applicationContext

            refreshVbmetaAvailability()
            if (!isAdded) {
                return@launch
            }

            val granted = withContext(Dispatchers.IO) {
                runCatching {
                    Shell.getShell()
                    Shell.isAppGrantedRoot() == true
                }.getOrDefault(false)
            }
            if (!isAdded) {
                return@launch
            }

            val wasGranted = prefs.hasRoot
            prefs.hasRoot = granted
            applyRootGating(granted)

            if (!granted && wasGranted) {
                // Asking for root is only reported once (on the transition), so
                // opening this page without root stays quiet.
                UpdaterJob.scheduleImmediate(appContext, UpdaterThread.Action.NO_ROOT)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppUpdater.state.collect { state ->
                    prefAppUpdate.summary = AppUpdateUi.summary(context, state)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.vbmetaStatus.collect { status ->
                    if (status != null) {
                        Log.d(TAG, "VBMeta status: $status")
                    }
                }
            }
        }

        // No big title on this page: the small one is always shown.
        HeaderController(requireActivity(), hasLargeTitle = false)
            .bind(getString(R.string.page_settings))
    }

    override fun onStart() {
        super.onStart()

        preferenceScreen.sharedPreferences!!.registerOnSharedPreferenceChangeListener(this)

        if (!isHidden) {
            refreshOnShow()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)

        if (!hidden) {
            refreshOnShow()
        }
    }

    /**
     * Re-reads what the page shows each time it comes back on screen.
     *
     * Root state can change between visits (Magisk updated, module removed,
     * permission revoked), so the rows are probed again instead of trusting the
     * last result. The probes run off the main thread, so the page itself
     * appears at once.
     */
    private fun refreshOnShow() {
        viewModel.refreshVbmetaStatus()
        refreshRootStatus()
    }

    override fun onStop() {
        super.onStop()

        preferenceScreen.sharedPreferences!!.unregisterOnSharedPreferenceChangeListener(this)
    }

    private fun refreshOtaUrl() {
        prefOtaUrl.summary = prefs.otaUrl?.toString()
            ?: getString(R.string.pref_ota_url_desc_none)
    }

    private fun getOtaLocalFileName(uriString: String): String {
        return try {
            val uri = Uri.parse(uriString)
            var name: String? = null
            requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) name = cursor.getString(idx)
                }
            }
            name ?: uri.lastPathSegment ?: uriString
        } catch (_: Exception) {
            uriString
        }
    }

    private fun refreshOtaLocalFile() {
        val uri = prefs.otaLocalUri
        prefOtaLocalFile.summary = if (uri != null) {
            val fileName = getOtaLocalFileName(uri)
            getString(R.string.pref_ota_local_desc_set, fileName)
        } else {
            getString(R.string.pref_ota_local_desc_none)
        }
    }

    /**
     * Repaints the rows from the last detection.
     *
     * The second line of the Magisk row states what the next OTA will do with
     * root, which follows the Magisk patch switch - so flipping that switch has
     * to redraw the row immediately instead of waiting for the next probe.
     */
    private fun redrawRootRows() {
        renderRootStatus(lastModule, lastMagisk, lastRootGranted)
    }

    /** Asking for a shell is what triggers the root prompt. */
    private fun checkRootAndMagisk() {
        Shell.getShell {
            prefs.hasRoot = Shell.isAppGrantedRoot() == true
            refreshRootStatus()
        }
    }

    /**
     * Fills the two root rows that now live at the top of this page.
     *
     * Detection runs off the main thread because every probe goes through a root
     * shell, and the shell's error text is only trusted when the command itself
     * reported success (otherwise it is shown as if it were a version).
     */
    private fun refreshRootStatus() {
        lifecycleScope.launch {
            val module = withContext(Dispatchers.IO) { detectRootModule() }
            val magisk = withContext(Dispatchers.IO) { detectMagisk() }
            val rootGranted = withContext(Dispatchers.IO) {
                runCatching { Shell.isAppGrantedRoot() == true }.getOrDefault(false)
            }

            if (!isAdded) {
                return@launch
            }

            prefs.rootModuleName = module?.first
            prefs.rootModuleVersion = module?.second
            prefs.rootMagiskInstalled = magisk.installed
            prefs.rootMagiskVersion = magisk.version
            prefs.rootStatusCached = true

            // Root can be granted or revoked while this page is already on screen
            // (the user opens the Magisk prompt, or the module is removed), so the
            // switches have to follow the fresh probe instead of keeping whatever
            // the very first probe set.
            prefs.hasRoot = rootGranted
            if (rootGranted) {
                refreshVbmetaAvailability()
            }
            applyRootGating(rootGranted)
            renderRootStatus(module, magisk, rootGranted)
        }
    }

    /** Renders the rows from the last detection, so the first frame is complete. */
    private fun showCachedRootStatus() {
        if (!prefs.rootStatusCached) {
            // Nothing has been detected yet: keep the rows at their populated
            // size with a placeholder instead of leaving them one line short.
            val pending = getString(R.string.root_status_pending)

            prefModuleRow.summary = pending
            prefMagiskRow.summary = pending
            prefMagiskRow.rootValue = getString(
                if (prefs.hasRoot) R.string.home_root_granted
                else R.string.home_root_not_granted
            )
            prefMagiskRow.rootError = !prefs.hasRoot
            return
        }

        val module = prefs.rootModuleName?.let { it to (prefs.rootModuleVersion ?: "") }
        val magisk = MagiskState(prefs.rootMagiskInstalled, prefs.rootMagiskVersion)

        renderRootStatus(module, magisk, prefs.hasRoot)
        // Apply the last known gating on the cached pass too, otherwise the
        // switches are drawn enabled and then grey out a few frames later.
        applyRootGating(prefs.hasRoot)
    }

    /**
     * Adds the red "grant root" line under a switch, or removes it again.
     *
     * The switch keeps its stored value while root is missing - it is only
     * disabled - so the line explains why it cannot be changed instead of the
     * app silently discarding the user's choice.
     */
    /**
     * Enables or disables every root-gated switch and refreshes the red hint.
     *
     * Nothing is cleared: the switches keep their stored values while they are
     * disabled, so granting root later restores the user's own choice. "Disable
     * verity only" additionally stays off while its parent switch is off, which
     * is what the preference dependency already expresses.
     */
    private fun applyRootGating(granted: Boolean) {
        val vbmetaEnabled = granted && !vbmetaBlocked

        prefMagiskPatch.isEnabled = granted
        prefVbmetaPatch.isEnabled = vbmetaEnabled
        prefVerityOnly.isEnabled = vbmetaEnabled && prefVbmetaPatch.isChecked

        // "Grant root permission" only goes on the Magisk row. The vbmeta rows
        // are greyed by the vbmeta state as well, and on a stock vbmeta root
        // does not make them usable, so asking for it there would be noise.
        showRootHint(prefMagiskPatch, !granted)
        showRootHint(prefVbmetaPatch, false)
        showRootHint(prefVerityOnly, false)
    }

    /**
     * Upstream refuses to disable verity on top of a stock vbmeta, so the vbmeta
     * switches are grey whenever the running slot still has flags 0. The read
     * needs a root shell, so the last known answer is kept when it comes back
     * empty (root revoked, shell unavailable).
     */
    private suspend fun refreshVbmetaAvailability() {
        val flags = withContext(Dispatchers.IO) {
            runCatching { UpdaterThread.getVbmetaFlags(active = true) }.getOrNull()
        }
        if (flags != null) {
            vbmetaBlocked = flags == 0.toByte()
            if (vbmetaBlocked) {
                prefVbmetaPatch.isChecked = false
            }
        }
    }

    private fun showRootHint(pref: Preference, needed: Boolean) {
        val base = when (pref) {
            prefMagiskPatch -> getString(R.string.pref_magisk_patch_desc)
            prefVbmetaPatch -> getString(R.string.pref_vbmeta_patch_desc)
            prefVerityOnly -> getString(R.string.pref_verity_only_desc)
            else -> return
        }

        if (!needed) {
            pref.summary = base
            return
        }

        val text = SpannableStringBuilder(base)
        text.append('\n')
        val start = text.length
        text.append(getString(R.string.pref_root_required_hint))
        text.setSpan(
            ForegroundColorSpan(
                MaterialColors.getColor(requireContext(), androidx.appcompat.R.attr.colorError, 0)
            ),
            start,
            text.length,
            0,
        )
        pref.summary = text
    }

    private fun renderRootStatus(
        module: Pair<String, String>?,
        magisk: MagiskState,
        rootGranted: Boolean,
    ) {
        lastModule = module
        lastMagisk = magisk
        lastRootGranted = rootGranted

        prefModuleRow.summary = module?.let {
            getString(R.string.home_module_active, it.first, it.second)
        } ?: getString(R.string.home_module_inactive)

        // "Installed [version]" plus the line that says what the next OTA will
        // do with root. Without root nothing is patched, so the line states that
        // instead of following the switch, and it is red whenever it disagrees
        // with what is actually installed.
        val magiskText = SpannableStringBuilder()
        when {
            !magisk.installed -> magiskText.append(getString(R.string.pref_magisk_status_not_installed))
            magisk.version != null -> {
                magiskText.append(getString(R.string.pref_magisk_status_installed))
                magiskText.append(" [").append(magisk.version).append(']')
            }
            else -> magiskText.append(getString(R.string.pref_magisk_status_installed))
        }

        val patchAfterOta = prefs.magiskPatch && rootGranted
        magiskText.append('\n')
        val otaLineStart = magiskText.length
        magiskText.append(
            getString(
                if (patchAfterOta) R.string.pref_magisk_ota_status_installed
                else R.string.pref_magisk_ota_status_not_installed
            )
        )
        val magiskMatchesPlan = patchAfterOta == magisk.installed
        // The rows are rendered from onCreatePreferences as well, before this
        // fragment has a view, so resolve the colour against the context.
        magiskText.setSpan(
            ForegroundColorSpan(
                MaterialColors.getColor(
                    requireContext(),
                    if (magiskMatchesPlan) com.google.android.material.R.attr.colorOnSurfaceVariant
                    else androidx.appcompat.R.attr.colorError,
                    0,
                )
            ),
            otaLineStart,
            magiskText.length,
            0,
        )
        prefMagiskRow.summary = magiskText

        prefMagiskRow.rootValue = getString(
            if (rootGranted) R.string.home_root_granted else R.string.home_root_not_granted
        )
        prefMagiskRow.rootError = !rootGranted
    }

    /**
     * Runs one shell line and returns its first output line, or `null` when the
     * command failed.
     *
     * The argument must be a single string: [Shell.cmd] with several arguments
     * runs each of them as its own line, so `cmd("magisk", "-v")` would try to
     * execute `magisk` without arguments and then a nonexistent `-v`.
     */
    private fun runRoot(command: String): String? = try {
        val result = Shell.cmd(command).exec()
        if (result.isSuccess) {
            result.out.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    private fun detectRootModule(): Pair<String, String>? {
        runRoot("magisk -v")?.let { return "Magisk" to it.substringBefore(':') }
        runRoot("ksud -V")?.let { return "KernelSU" to it.substringAfter(' ').trim() }
        runRoot("apd -V")?.let { return "APatch" to it.substringAfter(' ').trim() }

        return null
    }

    private data class MagiskState(val installed: Boolean, val version: String?)

    private fun detectMagisk(): MagiskState {
        val version = runRoot("magisk -v") ?: return MagiskState(false, null)
        val code = runRoot("magisk -V")

        return MagiskState(
            installed = true,
            version = if (code.isNullOrEmpty()) version else "$version ($code)",
        )
    }

    private fun refreshVersion() {
        prefVersion.summary = "${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})"
    }

    private fun performAction() {
        val context = requireContext()

        if (Permissions.haveRequired(context)) {
            if (Notifications.areEnabled(context)) {
                UpdaterJob.scheduleImmediate(requireContext(), scheduledAction)
            } else {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                startActivity(intent)
            }
        } else {
            requestPermissionRequired.launch(Permissions.REQUIRED)
        }
    }

    /**
     * List preferences show their options as a dropdown under their own row
     * instead of a centred dialog; everything else keeps the default dialog.
     */
    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference is ListPreference) {
            val host = activity as? SettingsActivity
            val fresh = host != null && host.hasFreshTouch()
            val touchX = if (fresh) host.lastTouchX else -1f
            val touchY = if (fresh) host.lastTouchY else -1f
            if (PreferenceDropdown.show(this, preference, touchX, touchY)) {
                return
            }
        }

        super.onDisplayPreferenceDialog(preference)
    }

    override fun onPreferenceClick(preference: Preference): Boolean {
        when (preference) {
            prefOtaUrl -> {
                OtaUrlDialogFragment().show(parentFragmentManager.beginTransaction(),
                    OtaUrlDialogFragment.TAG)
                return true
            }
            prefOtaLocalFile -> {
                val currentUri = prefs.otaLocalUri
                if (currentUri != null) {
                    val fileName = getOtaLocalFileName(currentUri)
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.pref_ota_local_dialog_title)
                        .setMessage(getString(R.string.pref_ota_local_dialog_msg, fileName))
                        .setPositiveButton(R.string.pref_ota_local_dialog_reselect) { _, _ ->
                            openDocumentLauncher.launch(arrayOf("*/*"))
                        }
                        .setNegativeButton(R.string.pref_ota_local_dialog_clear) { _, _ ->
                            prefs.otaLocalUri = null
                            refreshOtaLocalFile()
                            refreshOtaUrl()
                        }
                        .setNeutralButton(android.R.string.cancel, null)
                        .show()
                } else {
                    openDocumentLauncher.launch(arrayOf("*/*"))
                }
                return true
            }
            prefVersion -> {
                val uri = Uri.parse(BuildConfig.PROJECT_URL)
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                return true
            }
            prefAppUpdate -> {
                AppUpdateUi.perform(this)
                return true
            }
            prefOpenLogDir -> {
                openLogDirectory()
                return true
            }
            prefCreateSupportFile -> {
                val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
                val filename = "pu_support_$timestamp.zip"
                createDocumentLauncher.launch(filename)
                return true
            }
        }

        return false
    }

    /**
     * Every row that is not a dropdown ticks when tapped. The dropdowns are left
     * alone: they buzz harder when the menu opens.
     *
     * This is the fragment's own hook rather than a listener on the preference
     * manager: PreferenceFragmentCompat installs itself there in onStart, which
     * would overwrite anything set in onCreatePreferences.
     */
    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (preference !is ListPreference) {
            Haptics.light(view)
        }
        return super.onPreferenceTreeClick(preference)
    }

    /**
     * Hands the log directory to the system "open with" dialog.
     *
     * There is no single intent every file manager answers to: DocumentsUI wants
     * a SAF document URI with `vnd.android.document/directory`, others take
     * `resource/folder` or `inode/directory`, and some managers (MT
     * Manager and friends) only register `file://` URIs. So every flavour is
     * probed and every app that answers is handed to the platform chooser as an
     * explicit target. The dialog itself stays the platform's own.
     *
     * The chooser's primary slot is the files app, pinned by component. Leaving
     * it implicit lets the framework resolve whatever else claims the directory
     * type on its own — Google Drive's preview activity takes the wildcard MIME
     * type and would quietly add a cloud entry that cannot read local storage.
     *
     * The path is copied instead when nothing resolves: app-private storage has
     * no document URI, and a manager opened over `/sdcard/Android/data` needs
     * root to reach it anyway.
     */
    private fun openLogDirectory() {
        val context = requireContext()
        val logDir = LogLocation.directory(context)
        val externalDir = Environment.getExternalStorageDirectory()
        val path = logDir.absolutePath

        if (!logDir.startsWith(externalDir)) {
            copyLogDirectoryPath(context, path)
            return
        }

        val relPath = logDir.relativeTo(externalDir).path
        val docUri = DocumentsContract.buildDocumentUri(
            DOCUMENTSUI_AUTHORITY, "primary:$relPath")
        val fileUri = Uri.fromFile(logDir)

        class Probe(val uri: Uri, val type: String, val generic: Boolean)

        // The SAF document URI comes first so apps that accept both forms get
        // the one with a real permission grant. The raw path then picks up the
        // managers whose filter insists on `file://`, and the last pass catches
        // MT Manager and its peers: they never declare a folder type, only that
        // they open "any file" (`application/*`). They do understand a
        // directory path and list it, given root.
        val probes = DIRECTORY_MIME_TYPES.map { Probe(docUri, it, false) } +
            DIRECTORY_MIME_TYPES.map { Probe(fileUri, it, false) } +
            Probe(fileUri, OCTET_STREAM, generic = true)

        // The "any file" pass is a magnet for viewers: the Google app and Drive
        // register `application/octet-stream` only to preview or upload a file,
        // and would open nothing useful here. What actually separates a file
        // manager is that it asked for all-files access, so anything else found
        // through the generic pass is dropped.
        fun canBrowseAllFiles(pkg: String): Boolean =
            try {
                context.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                    .requestedPermissions
                    ?.contains(Manifest.permission.MANAGE_EXTERNAL_STORAGE) == true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }

        val targets = LinkedHashMap<String, Intent>()
        for (probe in probes) {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(probe.uri, probe.type)
            for (resolve in context.packageManager.queryIntentActivities(intent, 0)) {
                val info = resolve.activityInfo ?: continue
                val pkg = info.packageName
                if (pkg == context.packageName || targets.containsKey(pkg)) {
                    continue
                }
                if (probe.generic && !canBrowseAllFiles(pkg)) {
                    continue
                }
                targets[pkg] = Intent(Intent.ACTION_VIEW)
                    .setComponent(ComponentName(pkg, info.name))
                    .setDataAndType(probe.uri, probe.type)
            }
        }

        if (targets.isEmpty()) {
            copyLogDirectoryPath(context, path)
            return
        }

        // Pin the files app when it is present; otherwise fall back to the
        // implicit SAF intent.
        val pinned = Intent(Intent.ACTION_VIEW)
            .setComponent(ComponentName(DOCUMENTSUI_PACKAGE, DOCUMENTSUI_ACTIVITY))
            .setDataAndType(docUri, DIRECTORY_MIME_TYPES.first())
        val base = if (context.packageManager.queryIntentActivities(pinned, 0).isNotEmpty()) {
            pinned
        } else {
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, DIRECTORY_MIME_TYPES.first())
        }
        val basePkgs = context.packageManager.queryIntentActivities(base, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()

        val extras = targets.filterKeys { it !in basePkgs }.values.toTypedArray()

        val chooser = Intent.createChooser(base, getString(R.string.pref_open_log_dir_name))
        if (extras.isNotEmpty()) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extras)
        }

        try {
            startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            // The resolving app was removed between the probe and the tap.
            copyLogDirectoryPath(context, path)
        }
    }

    private fun copyLogDirectoryPath(context: Context, path: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(
            ClipData.newPlainText(context.getString(R.string.pref_open_log_dir_name), path)
        )
        Toast.makeText(context, context.getString(R.string.toast_log_dir_copied), Toast.LENGTH_SHORT)
            .show()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        when (preference) {
            prefVbmetaPatch, prefVerityOnly -> {
                val newBoolean = newValue as Boolean
                val status = viewModel.vbmetaStatus.value
                val showAlert = if (status == null) {
                    true
                } else if (status !is SettingsViewModel.VbmetaStatus.Success) {
                    true
                } else if (preference == prefVerityOnly) {
                    if (newBoolean && status.patch != SettingsViewModel.VbmetaStatus.PatchState.VerityDisabled) {
                        true
                    } else {
                        !newBoolean && status.patch != SettingsViewModel.VbmetaStatus.PatchState.Disabled
                    }
                } else {
                    !newBoolean && status.patch != SettingsViewModel.VbmetaStatus.PatchState.Enabled
                }
                if (!showAlert) {
                    return true
                }
                val switchPreference = preference as SwitchPreferenceCompat
                MaterialAlertDialogBuilder(requireContext()).apply {
                    setTitle(getString(R.string.dialog_vbmeta_title))
                    setMessage(getString(R.string.dialog_vbmeta_message))
                    setPositiveButton(R.string.dialog_action_ok) { _, _ -> switchPreference.isChecked = !switchPreference.isChecked }
                    setNegativeButton(R.string.dialog_action_cancel, null)
                }.show()
            }
        }

        return false
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            Preferences.PREF_OTA_URL -> {
                refreshOtaUrl()
            }
            Preferences.PREF_OTA_LOCAL_URI -> {
                refreshOtaLocalFile()
            }
            Preferences.PREF_UNMETERED_ONLY, Preferences.PREF_BATTERY_NOT_LOW,
            Preferences.PREF_NOTIFICATION_FREQUENCY -> {
                // The interval is decided when the job is scheduled, so a new
                // frequency would otherwise only apply on the next app start.
                UpdaterJob.schedulePeriodic(requireContext(), true)
            }
            Preferences.PREF_AUTOMATIC_SWITCH_SLOT -> {
                prefAutomaticReboot.isChecked = false
            }
            Preferences.PREF_MAGISK_PATCH, Preferences.PREF_VBMETA_PATCH, Preferences.PREF_VERITY_ONLY -> {
                if (key == Preferences.PREF_VBMETA_PATCH) {
                    prefVerityOnly.isChecked = false
                }
                prefs.mismatchAllowed = false
                redrawRootRows()
            }
            Preferences.PREF_ALLOW_REINSTALL -> {
                if (prefs.allowReinstall) {
                    scheduledAction = UpdaterThread.Action.CHECK
                    performAction()
                } else {
                    prefs.updateNotified = false
                }
            }
        }
    }

    private fun createSupportFile(destUri: Uri) {
        // Show progress dialog FIRST before starting any work
        val progressDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.dialog_support_file_title)
            .setMessage(R.string.dialog_support_file_processing)
            .setCancelable(false)
            .create()
        progressDialog.show()

        // Use a coroutine to perform the file operations off the main thread
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val filesDir = LogLocation.directory(requireContext())
                val logcatFile = File(filesDir, "logcat.log")

                val updateEnginePid = Shell.cmd("ps -A | grep update_engine | grep -v grep | awk '{print $2}'").exec().out.firstOrNull()?.trim() ?: ""
                val appPid = Shell.cmd("ps -A | grep ${BuildConfig.APPLICATION_ID} | grep -v grep | awk '{print $2}'").exec().out.firstOrNull()?.trim() ?: ""

                val command = "logcat -d -b all -v threadtime | grep -i -E '(update_engine|pixelupdater|PixelUpdater|${BuildConfig.APPLICATION_ID}" +
                        (if (updateEnginePid.isNotEmpty()) "|$updateEnginePid" else "") +
                        (if (appPid.isNotEmpty()) "|$appPid" else "") +
                        ")' > ${logcatFile.absolutePath}"

                Shell.cmd(command).exec()

                val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
                val filename = "pu_support_$timestamp.zip"

                val contentResolver = requireContext().contentResolver
                val finalUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        DocumentsContract.renameDocument(contentResolver, destUri, filename) ?: destUri
                    } catch (e: Exception) {
                        destUri
                    }
                } else {
                    destUri
                }

                contentResolver.openOutputStream(finalUri)?.use { outputStream ->
                    ZipOutputStream(BufferedOutputStream(outputStream)).use { zipOut ->
                        zipDirectory(filesDir, filesDir.name, zipOut)
                    }
                }

                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.toast_support_file_success, filename),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.toast_support_file_failure, e.message),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun zipDirectory(fileOrDir: File, path: String, zipOut: ZipOutputStream) {
        if (fileOrDir.isDirectory) {
            if (path.isNotEmpty()) {
                val entry = ZipEntry("$path/")
                zipOut.putNextEntry(entry)
                zipOut.closeEntry()
            }

            fileOrDir.listFiles()?.forEach { childFile ->
                val childPath = if (path.isEmpty()) childFile.name else "$path/${childFile.name}"
                zipDirectory(childFile, childPath, zipOut)
            }
        } else {
            try {
                FileInputStream(fileOrDir).use { input ->
                    val entry = ZipEntry(path)
                    zipOut.putNextEntry(entry)
                    BufferedInputStream(input).use { bufferedInput ->
                        val buffer = ByteArray(8192)
                        var len: Int
                        while (bufferedInput.read(buffer).also { len = it } > 0) {
                            zipOut.write(buffer, 0, len)
                        }
                    }
                    zipOut.closeEntry()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to add file to ZIP: ${fileOrDir.absolutePath}", e)
            }
        }
    }

    companion object {
        private const val DOCUMENTSUI_AUTHORITY = "com.android.externalstorage.documents"
        private const val DOCUMENTSUI_PACKAGE = "com.android.documentsui"
        private const val DOCUMENTSUI_ACTIVITY = "com.android.documentsui.files.FilesActivity"

        /** Any-file MIME type: the only one generic file managers register for. */
        private const val OCTET_STREAM = "application/octet-stream"

        /**
         * Directory MIME types that file managers ask for. DocumentsUI takes the
         * SAF one; Material Files and similar declare all three.
         */
        private val DIRECTORY_MIME_TYPES = listOf(
            "vnd.android.document/directory",
            "resource/folder",
            "inode/directory",
        )

        private val TAG = SettingsFragment::class.java.simpleName
    }
}
