/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-FileCopyrightText: 2023 Andrew Gunnerson
 * SPDX-FileContributor: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.github.pixelupdater.pixelupdater.updater.UpdaterThread
import java.net.URL

class Preferences(context: Context) {
    companion object {
        const val CATEGORY_CERTIFICATES = "certificates"
        const val CATEGORY_DEBUG = "debug"

        const val PREF_CHECK_FOR_UPDATES = "check_for_updates"
        const val PREF_HEADER_TITLE = "header_title"
        const val PREF_STATUS_CARD = "status_card"
        const val PREF_NOTIFICATION_FREQUENCY = "notification_frequency"
        const val PREF_AUTOMATIC_CHECK = "automatic_check"
        const val PREF_DISABLE_PINNING_NETWORK_ID = "disable_pinning_network_id"
        const val PREF_UNMETERED_ONLY = "unmetered_only"
        const val PREF_BATTERY_NOT_LOW = "battery_not_low"
        const val PREF_SKIP_POSTINSTALL = "skip_postinstall"
        const val PREF_MAGISK_PATCH = "magisk_patch"
        const val PREF_VBMETA_PATCH = "vbmeta_patch"
        const val PREF_AUTOMATIC_SWITCH_SLOT = "automatic_switch_slot"
        const val PREF_AUTOMATIC_REBOOT = "automatic_reboot"
        const val PREF_ANDROID_VERSION = "android_version"
        const val PREF_FINGERPRINT = "fingerprint"
        const val PREF_BOOT_SLOT = "boot_slot"
        const val PREF_BOOTLOADER_STATUS = "bootloader_status"
        const val PREF_MAGISK_STATUS = "magisk_status"
        const val PREF_ROOT_MODULE_ROW = "root_module_row"
        const val PREF_ROOT_MAGISK_ROW = "root_magisk_row"
        const val PREF_VBMETA_STATUS = "vbmeta_status"
        const val PREF_NO_CERTIFICATES = "no_certificates"
        const val PREF_VERSION = "version"
        const val PREF_OPEN_LOG_DIR = "open_log_dir"
        const val PREF_OTA_URL = "ota_url"
        const val PREF_OTA_LOCAL_FILE = "ota_local_file"
        const val PREF_OTA_LOCAL_URI = "ota_local_uri"
        private const val PREF_OTA_LOCAL_COPIED_URI = "ota_local_copied_uri"
        const val PREF_BETA_CHANNEL = "use_beta_channel"
        const val PREF_ALLOW_REINSTALL = "allow_reinstall"
        const val PREF_SHOW_CARRIER_BUILDS = "show_carrier_builds"
        const val PREF_REVERT_COMPLETED = "revert_completed"
        const val PREF_VERITY_ONLY = "verity_only"
        const val PREF_CREATE_SUPPORT_FILE = "create_support_file"
        const val PREF_LANGUAGE = "language"
        const val PREF_APP_UPDATE = "app_update"
        const val PREF_APP_AUTO_UPDATE = "app_auto_update"

        // KMI-aware OTA guard and kernel tracking.
        const val PREF_KMI_GUARD = "kmi_guard"
        const val PREF_KERNEL_UPDATE_CHECK = "kernel_update_check"
        const val PREF_KERNEL_REPO = "kernel_repo"
        const val PREF_KERNEL_CHECK_FREQUENCY = "kernel_check_frequency"
        const val PREF_KERNEL_STATUS_ROW = "kernel_status_row"
        const val PREF_KERNEL_AUTO_FLASH = "kernel_auto_flash"

        /** Default GitHub repository (owner/name) of the custom kernel. */
        const val DEFAULT_KERNEL_REPO = "asdfmonster261/heybooboo-kernel"

        // Not associated with a UI preference
        private const val PREF_APP_UPDATE_NOTIFIED = "app_update_notified"
        private const val PREF_STAGED_APP_VERSION = "staged_app_version"
        private const val PREF_STAGED_APP_VERSION_CODE = "staged_app_version_code"
        private const val PREF_STAGED_APP_BOOT_COUNT = "staged_app_boot_count"
        private const val PREF_LAST_CHECK_AT = "last_check_at"

        private const val PREF_OTA_CACHE = "ota_cache"
        private const val PREF_TARGET_OTA = "target_ota"
        private const val PREF_PAYLOAD_PROPERTIES_CACHE = "payload_properties_cache"
        private const val PREF_ALERT_CACHE = "alert_cache"
        private const val PREF_HAS_ROOT = "has_root"
        private const val PREF_LAST_VBMETA_STATE = "last_vbmeta_state"
        private const val PREF_MISMATCH_ALLOWED = "mismatch_allowed"
        private const val PREF_UPDATE_NOTIFIED = "update_notified"
        private const val PREF_DEBUG_MODE = "debug_mode"

        // Last root status that was detected, kept so the settings page can
        // render its status rows on the very first frame instead of growing
        // them a moment later (which makes the whole list jump).
        private const val PREF_ROOT_STATUS_CACHED = "root_status_cached"
        private const val PREF_ROOT_MODULE_NAME = "root_module_name"
        private const val PREF_ROOT_MODULE_VERSION = "root_module_version"
        private const val PREF_ROOT_MAGISK_INSTALLED = "root_magisk_installed"
        private const val PREF_ROOT_MAGISK_VERSION = "root_magisk_version"

        // Not associated with a UI preference: KMI guard bookkeeping.
        private const val PREF_PENDING_OTA_VERSION = "pending_ota_version"
        private const val PREF_PENDING_OTA_KMI = "pending_ota_kmi"
        private const val PREF_LAST_KERNEL_CHECK_AT = "last_kernel_check_at"
        private const val PREF_LATEST_KERNEL_TAG = "latest_kernel_tag"
        private const val PREF_KERNEL_UPDATE_NOTIFIED_TAG = "kernel_update_notified_tag"
        private const val PREF_SYSTEM_READY_NOTIFIED_KMI = "system_ready_notified_kmi"
        private const val PREF_LAST_KERNEL_FLASHED_TAG = "last_kernel_flashed_tag"
        private const val PREF_EARLY_KMI_WARNED_VERSION = "early_kmi_warned_version"
        private const val PREF_LAST_KERNEL_BOOT_BACKUP = "last_kernel_boot_backup"
        private const val PREF_CURRENT_KERNEL_RELEASE = "current_kernel_release"
    }

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

    /**
     * Language override for the app interface: [AppLocale.SYSTEM] or a BCP-47
     * tag. Defaults to the system language.
     */
    var language: String
        get() = prefs.getString(PREF_LANGUAGE, AppLocale.DEFAULT)!!
        set(value) = prefs.edit { putString(PREF_LANGUAGE, AppLocale.sanitize(value)) }

    /** Whether new versions of the app itself are installed in the background. */
    var appAutoUpdate: Boolean
        get() = prefs.getBoolean(PREF_APP_AUTO_UPDATE, true)
        set(enabled) = prefs.edit { putBoolean(PREF_APP_AUTO_UPDATE, enabled) }

    /** Version code of the last app version the user was notified about. */
    var appUpdateNotified: Int
        get() = prefs.getInt(PREF_APP_UPDATE_NOTIFIED, 0)
        set(versionCode) = prefs.edit { putInt(PREF_APP_UPDATE_NOTIFIED, versionCode) }

    /** App version that has been installed and waits for a reboot. */
    val stagedAppVersion: String
        get() = prefs.getString(PREF_STAGED_APP_VERSION, "")!!
    val stagedAppVersionCode: Int
        get() = prefs.getInt(PREF_STAGED_APP_VERSION_CODE, 0)

    /** The device's boot count when [stagedAppVersion] was installed. */
    val stagedAppBootCount: Int
        get() = prefs.getInt(PREF_STAGED_APP_BOOT_COUNT, 0)

    fun setStagedApp(version: String, versionCode: Int, bootCount: Int) = prefs.edit {
        putString(PREF_STAGED_APP_VERSION, version)
        putInt(PREF_STAGED_APP_VERSION_CODE, versionCode)
        putInt(PREF_STAGED_APP_BOOT_COUNT, bootCount)
    }

    var isDebugMode: Boolean
        get() = prefs.getBoolean(PREF_DEBUG_MODE, false)
        set(enabled) = prefs.edit { putBoolean(PREF_DEBUG_MODE, enabled) }

    // TODO: Use Jetpack DataStore instead of SharedPreferences?
    /** Wall clock time of the last completed update check, 0 if none yet. */
    var lastCheckAt: Long
        get() = prefs.getLong(PREF_LAST_CHECK_AT, 0L)
        set(value) = prefs.edit { putLong(PREF_LAST_CHECK_AT, value) }

    /** True once the root status below has been detected at least once. */
    var rootStatusCached: Boolean
        get() = prefs.getBoolean(PREF_ROOT_STATUS_CACHED, false)
        set(value) = prefs.edit { putBoolean(PREF_ROOT_STATUS_CACHED, value) }

    /** Root module name (Magisk/KernelSU/APatch), null when none was found. */
    var rootModuleName: String?
        get() = prefs.getString(PREF_ROOT_MODULE_NAME, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_ROOT_MODULE_NAME) else putString(PREF_ROOT_MODULE_NAME, value)
        }

    var rootModuleVersion: String?
        get() = prefs.getString(PREF_ROOT_MODULE_VERSION, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_ROOT_MODULE_VERSION)
            else putString(PREF_ROOT_MODULE_VERSION, value)
        }

    var rootMagiskInstalled: Boolean
        get() = prefs.getBoolean(PREF_ROOT_MAGISK_INSTALLED, false)
        set(value) = prefs.edit { putBoolean(PREF_ROOT_MAGISK_INSTALLED, value) }

    var rootMagiskVersion: String?
        get() = prefs.getString(PREF_ROOT_MAGISK_VERSION, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_ROOT_MAGISK_VERSION)
            else putString(PREF_ROOT_MAGISK_VERSION, value)
        }

    var otaCache: String
        get() = prefs.getString(PREF_OTA_CACHE, "")!!
        set(cache) = prefs.edit { putString(PREF_OTA_CACHE, cache) }

    // TODO: Clear this somewhere?
    var targetOta: String
        get() = prefs.getString(PREF_TARGET_OTA, "")!!
        set(target) = prefs.edit { putString(PREF_TARGET_OTA, target) }

    // TODO: Clear this somewhere?
    var payloadPropertiesCache: String
        get() = prefs.getString(PREF_PAYLOAD_PROPERTIES_CACHE, "")!!
        set(cache) = prefs.edit { putString(PREF_PAYLOAD_PROPERTIES_CACHE, cache) }

    // TODO: Clear this somewhere?
    var alertCache: String
        get() = prefs.getString(PREF_ALERT_CACHE, "")!!
        set(cache) = prefs.edit { putString(PREF_ALERT_CACHE, cache) }

    /** Whether root has been granted. */
    var hasRoot: Boolean
        get() = prefs.getBoolean(PREF_HAS_ROOT, true)
        set(value) = prefs.edit { putBoolean(PREF_HAS_ROOT, value) }

    /** Last known vbmeta state. */
    var lastVbmetaState: Int
        get() = prefs.getInt(PREF_LAST_VBMETA_STATE, 0)
        set(value) = prefs.edit { putInt(PREF_LAST_VBMETA_STATE, value) }

    /** Whether a Magisk or Vbmeta configuration mismatch has been allowed. */
    var mismatchAllowed: Boolean
        get() = prefs.getBoolean(PREF_MISMATCH_ALLOWED, false)
        set(value) = prefs.edit { putBoolean(PREF_MISMATCH_ALLOWED, value) }

    /** Whether the user has previously been notified of an update. */
    var updateNotified: Boolean
        get() = prefs.getBoolean(PREF_UPDATE_NOTIFIED, false)
        set(value) = prefs.edit { putBoolean(PREF_UPDATE_NOTIFIED, value) }

    /** Whether to check for updates periodically. */
    var automaticCheck: Boolean
        get() = prefs.getBoolean(PREF_AUTOMATIC_CHECK, true)
        set(enabled) = prefs.edit { putBoolean(PREF_AUTOMATIC_CHECK, enabled) }

    /** How frequently to send notifications about pending updates. */
    var notificationFrequency: String
        get() = prefs.getString(PREF_NOTIFICATION_FREQUENCY, "daily")!!
        set(enabled) = prefs.edit { putString(PREF_NOTIFICATION_FREQUENCY, enabled) }

    /** Whether to only allow running when connected to an unmetered network. */
    var disablePinningNetworkId: Boolean
        get() = prefs.getBoolean(PREF_DISABLE_PINNING_NETWORK_ID, false)
        set(enabled) = prefs.edit { putBoolean(PREF_DISABLE_PINNING_NETWORK_ID, enabled) }

    var requireUnmetered: Boolean
        get() = prefs.getBoolean(PREF_UNMETERED_ONLY, true)
        set(enabled) = prefs.edit { putBoolean(PREF_UNMETERED_ONLY, enabled) }

    /** Whether to only allow running when battery is above the critical threshold. */
    var requireBatteryNotLow: Boolean
        get() = prefs.getBoolean(PREF_BATTERY_NOT_LOW, true)
        set(enabled) = prefs.edit { putBoolean(PREF_BATTERY_NOT_LOW, enabled) }

    /** Whether to skip optional post-install scripts in the OTA. */
    var skipPostInstall: Boolean
        get() = prefs.getBoolean(PREF_SKIP_POSTINSTALL, false)
        set(enabled) = prefs.edit { putBoolean(PREF_SKIP_POSTINSTALL, enabled) }

    /** Whether to magisk patch the installed OTA. */
    var magiskPatch: Boolean
        get() = prefs.getBoolean(PREF_MAGISK_PATCH, true)
        set(enabled) = prefs.edit { putBoolean(PREF_MAGISK_PATCH, enabled) }

    /** Whether to disable verity and verification in the installed OTA. */
    var vbmetaPatch: Boolean
        get() = prefs.getBoolean(PREF_VBMETA_PATCH, false)
        set(enabled) = prefs.edit { putBoolean(PREF_VBMETA_PATCH, enabled) }

    /** Whether to treat an equal fingerprint as an update. */
    var allowReinstall: Boolean
        get() = prefs.getBoolean(PREF_ALLOW_REINSTALL, false)
        set(enabled) = prefs.edit { putBoolean(PREF_ALLOW_REINSTALL, enabled) }

    /** Whether to show carrier builds. */
    var showCarrierBuilds: Boolean
        get() = prefs.getBoolean(PREF_SHOW_CARRIER_BUILDS, false)
        set(enabled) = prefs.edit { putBoolean(PREF_SHOW_CARRIER_BUILDS, enabled) }

    /** URL of OTA update. */
    var otaUrl: URL?
        get() = prefs.getString(PREF_OTA_URL, null)?.let { URL(it) }
        set(url) = prefs.edit {
            if (url == null) {
                remove(PREF_OTA_URL)
            } else {
                putString(PREF_OTA_URL, url.toString())
            }
            // Changing the OTA source invalidates any cached update results.
            remove(PREF_OTA_CACHE)
            remove(PREF_OTA_LOCAL_COPIED_URI)
        }

    /** Local OTA file URI (content://) selected from the file manager. */
    var otaLocalUri: String?
        get() = prefs.getString(PREF_OTA_LOCAL_URI, null)
        set(uri) = prefs.edit {
            if (uri == null) {
                remove(PREF_OTA_LOCAL_URI)
            } else {
                putString(PREF_OTA_LOCAL_URI, uri)
            }
            // Changing the OTA source invalidates any cached update results.
            remove(PREF_OTA_CACHE)
            remove(PREF_OTA_LOCAL_COPIED_URI)
        }

    /**
     * URI of the local OTA that has already been fully copied to
     * [com.github.pixelupdater.pixelupdater.updater.OtaPaths.OTA_PACKAGE_DIR].
     *
     * Only meaningful for content providers that cannot hand out a direct file
     * descriptor. It lets us reuse the existing copy instead of re-copying the
     * (multi-gigabyte) package on every check/install.
     */
    var otaLocalCopiedUri: String?
        get() = prefs.getString(PREF_OTA_LOCAL_COPIED_URI, null)
        set(uri) = prefs.edit {
            if (uri == null) {
                remove(PREF_OTA_LOCAL_COPIED_URI)
            } else {
                putString(PREF_OTA_LOCAL_COPIED_URI, uri)
            }
        }

    /** Whether to use beta channel. */
    var useBetaChannel: Boolean
        get() = prefs.getBoolean(PREF_BETA_CHANNEL, false)
        set(enabled) = prefs.edit { putBoolean(PREF_BETA_CHANNEL, enabled) }

    /** Whether to force switch slot on update. */
    var automaticSwitchSlot: Boolean
        get() = prefs.getBoolean(PREF_AUTOMATIC_SWITCH_SLOT, true)
        set(enabled) = prefs.edit { putBoolean(PREF_AUTOMATIC_SWITCH_SLOT, enabled) }

    /** Whether to automatically reboot on successful update. */
    var automaticReboot: Boolean
        get() = prefs.getBoolean(PREF_AUTOMATIC_REBOOT, false)
        set(enabled) = prefs.edit { putBoolean(PREF_AUTOMATIC_REBOOT, enabled) }

    /** Whether to disable only verity in the installed OTA. */
    var verityOnly: Boolean
        get() = prefs.getBoolean(PREF_VERITY_ONLY, false)
        set(enabled) = prefs.edit { putBoolean(PREF_VERITY_ONLY, enabled) }

    /**
     * Whether the KMI guard is active. When on, an OTA whose stock kernel KMI
     * does not match the running custom kernel is rolled back instead of being
     * allowed to boot. Defaults to on.
     */
    var kmiGuard: Boolean
        get() = prefs.getBoolean(PREF_KMI_GUARD, true)
        set(enabled) = prefs.edit { putBoolean(PREF_KMI_GUARD, enabled) }

    /** Whether to watch the custom kernel repository for new releases. */
    var kernelUpdateCheck: Boolean
        get() = prefs.getBoolean(PREF_KERNEL_UPDATE_CHECK, true)
        set(enabled) = prefs.edit { putBoolean(PREF_KERNEL_UPDATE_CHECK, enabled) }

    /** GitHub repository (owner/name) of the custom kernel. */
    var kernelRepo: String
        get() = prefs.getString(PREF_KERNEL_REPO, DEFAULT_KERNEL_REPO)!!
            .trim().ifEmpty { DEFAULT_KERNEL_REPO }
        set(value) = prefs.edit { putString(PREF_KERNEL_REPO, value.trim()) }

    /** How often the kernel repository is actually queried. */
    var kernelCheckFrequency: String
        get() = prefs.getString(PREF_KERNEL_CHECK_FREQUENCY, "daily")!!
        set(value) = prefs.edit { putString(PREF_KERNEL_CHECK_FREQUENCY, value) }

    /**
     * Stage 2: whether to automatically flash the custom kernel into the
     * inactive slot after a compatible OTA. Destructive, so off by default.
     */
    var kernelAutoFlash: Boolean
        get() = prefs.getBoolean(PREF_KERNEL_AUTO_FLASH, false)
        set(enabled) = prefs.edit { putBoolean(PREF_KERNEL_AUTO_FLASH, enabled) }

    /** Tag of the kernel release last flashed by auto-flash, for display. */
    var lastKernelFlashedTag: String?
        get() = prefs.getString(PREF_LAST_KERNEL_FLASHED_TAG, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_LAST_KERNEL_FLASHED_TAG)
            else putString(PREF_LAST_KERNEL_FLASHED_TAG, value)
        }

    /**
     * The real running kernel's release string (active slot's boot, read via
     * root), cached each check. The UI and tracker prefer this over uname, which
     * SUSFS spoofs. Null until the first successful root read.
     */
    var currentKernelRelease: String?
        get() = prefs.getString(PREF_CURRENT_KERNEL_RELEASE, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_CURRENT_KERNEL_RELEASE)
            else putString(PREF_CURRENT_KERNEL_RELEASE, value)
        }

    /** Path to the boot image backed up before the last standalone kernel update. */
    var lastKernelBootBackup: String?
        get() = prefs.getString(PREF_LAST_KERNEL_BOOT_BACKUP, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_LAST_KERNEL_BOOT_BACKUP)
            else putString(PREF_LAST_KERNEL_BOOT_BACKUP, value)
        }

    /** OTA version the user was last warned about pre-download, to avoid repeats. */
    var earlyKmiWarnedVersion: String?
        get() = prefs.getString(PREF_EARLY_KMI_WARNED_VERSION, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_EARLY_KMI_WARNED_VERSION)
            else putString(PREF_EARLY_KMI_WARNED_VERSION, value)
        }

    /** Wall clock time of the last completed kernel repository query. */
    var lastKernelCheckAt: Long
        get() = prefs.getLong(PREF_LAST_KERNEL_CHECK_AT, 0L)
        set(value) = prefs.edit { putLong(PREF_LAST_KERNEL_CHECK_AT, value) }

    /** Latest kernel release tag seen during the last query, for display. */
    var latestKernelTag: String?
        get() = prefs.getString(PREF_LATEST_KERNEL_TAG, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_LATEST_KERNEL_TAG) else putString(PREF_LATEST_KERNEL_TAG, value)
        }

    /** Kernel release tag the user was last notified about, to avoid repeats. */
    var kernelUpdateNotifiedTag: String?
        get() = prefs.getString(PREF_KERNEL_UPDATE_NOTIFIED_TAG, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_KERNEL_UPDATE_NOTIFIED_TAG)
            else putString(PREF_KERNEL_UPDATE_NOTIFIED_TAG, value)
        }

    /** KMI the user was last told was "now available", to avoid repeats. */
    var systemReadyNotifiedKmi: String?
        get() = prefs.getString(PREF_SYSTEM_READY_NOTIFIED_KMI, null)
        set(value) = prefs.edit {
            if (value == null) remove(PREF_SYSTEM_READY_NOTIFIED_KMI)
            else putString(PREF_SYSTEM_READY_NOTIFIED_KMI, value)
        }

    /**
     * An OTA that the guard rolled back because its kernel KMI is incompatible
     * with the running custom kernel, `null` when there is none pending.
     */
    var pendingIncompatibleOta: PendingOta?
        get() {
            val version = prefs.getString(PREF_PENDING_OTA_VERSION, null) ?: return null
            val kmi = prefs.getString(PREF_PENDING_OTA_KMI, null) ?: return null
            return PendingOta(version, kmi)
        }
        set(value) = prefs.edit {
            if (value == null) {
                remove(PREF_PENDING_OTA_VERSION)
                remove(PREF_PENDING_OTA_KMI)
            } else {
                putString(PREF_PENDING_OTA_VERSION, value.version)
                putString(PREF_PENDING_OTA_KMI, value.requiredKmi)
            }
        }

    /** A deferred OTA and the kernel KMI it needs. */
    data class PendingOta(val version: String, val requiredKmi: String)

    init {
        if (!prefs.contains(PREF_VBMETA_PATCH) && !prefs.contains(PREF_VERITY_ONLY)) {
            val flags = UpdaterThread.getVbmetaFlags(active = true)
            vbmetaPatch = flags != 0.toByte()
            verityOnly = flags == UpdaterThread.DISABLE_VERITY_FLAG
        }
    }
}
