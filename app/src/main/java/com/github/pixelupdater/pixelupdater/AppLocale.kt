/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-FileContributor: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import android.util.Log
import java.util.Locale

/**
 * Per-app language handling. The app ships with en, ru, uk and zh-rCN. The
 * system's own per-app locale API is not honoured for this app (it is installed
 * as a privileged system app, where `LocaleManager.setApplicationLocales()`
 * silently does nothing), so the language is forced by overriding the resources
 * of every context instead.
 */
object AppLocale {
    const val SYSTEM = "system"
    const val DEFAULT = SYSTEM

    /** What the language preference defaulted to before it followed the system. */
    private const val LEGACY_DEFAULT = "zh-CN"

    private const val TAG = "AppLocale"
    private val SUPPORTED = setOf(SYSTEM, "zh-CN", "en", "ru", "uk")

    fun sanitize(value: String?): String =
        if (value != null && value in SUPPORTED) value else DEFAULT

    /**
     * Maps any locale to the closest one the app actually ships resources for.
     *
     * Only `zh-rCN` exists for Chinese, so `zh-SG`, `zh-HK` or `zh-TW` would
     * otherwise fall through to the default (English) resources. Traditional
     * Chinese users getting Simplified Chinese is far better than English.
     */
    private fun supportedFor(locale: Locale): String? = when (locale.language) {
        "zh" -> "zh-CN"
        "en" -> "en"
        "ru" -> "ru"
        "uk" -> "uk"
        else -> null
    }

    /**
     * The system's own language list. The configuration of a context cannot be
     * used for this: it starts with the per-app locale once one has been set.
     */
    private fun systemLocales(context: Context): LocaleList = try {
        context.getSystemService(LocaleManager::class.java)?.systemLocales
    } catch (e: Exception) {
        Log.w(TAG, "Failed to query system locales", e)
        null
    } ?: context.resources.configuration.locales

    /** The app locale that best matches the current system language list. */
    fun resolveSystem(context: Context): String? {
        val locales = systemLocales(context)

        for (i in 0 until locales.size()) {
            supportedFor(locales[i])?.let { return it }
        }

        return null
    }

    private fun localesFor(value: String): LocaleList =
        if (value == SYSTEM) LocaleList.getEmptyLocaleList()
        else LocaleList.forLanguageTags(value)

    /**
     * Best-effort registration with the framework's per-app locale API, so that
     * the system language picker (where it exists) shows the same value. This is
     * a no-op where the API is not honoured; [wrap] is what actually changes the
     * language.
     */
    fun apply(context: Context, value: String) {
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        val desired = localesFor(sanitize(value))

        if (sameLocales(manager.applicationLocales, desired)) {
            return
        }

        Log.i(TAG, "Setting app locales to '${desired.toLanguageTags()}'")

        try {
            manager.applicationLocales = desired
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set app locales", e)
        }
    }

    private fun sameLocales(current: LocaleList, desired: LocaleList): Boolean {
        if (current.isEmpty || desired.isEmpty) {
            return current.isEmpty && desired.isEmpty
        }
        val a = current[0]
        val b = desired[0]
        return a.language == b.language && (b.country.isEmpty() || a.country == b.country)
    }

    /**
     * Returns a base context whose resources use the selected language.
     *
     * Call this from `attachBaseContext()` of the Application and every Activity.
     *
     * The night mode in the copied configuration is taken from the **live**
     * system configuration instead of from `base`: a base context can outlive a
     * system light/dark switch (the application context is created once per
     * process), and baking its uiMode into the override makes the app keep
     * rendering the old scheme - losing its dynamic colours - when the user
     * switches theme while the app is alive.
     */
    fun wrap(base: Context): Context {
        val stored = sanitize(Preferences(base).language)

        // "Follow the system" still has to be resolved to a locale the app has
        // resources for, otherwise a zh-SG system silently ends up in English.
        val value = if (stored == SYSTEM) resolveSystem(base) ?: return base else stored

        return try {
            val configuration = Configuration(base.resources.configuration)
            val nightMask = Configuration.UI_MODE_NIGHT_MASK
            val liveNight = Resources.getSystem().configuration.uiMode and nightMask
            configuration.uiMode = (configuration.uiMode and nightMask.inv()) or liveNight

            configuration.setLocale(Locale.forLanguageTag(value))
            configuration.setLocales(LocaleList.forLanguageTags(value))

            base.createConfigurationContext(configuration)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to override the context locale", e)
            base
        }
    }

    /**
     * Older versions defaulted to Simplified Chinese and stored that value as
     * soon as the settings page was opened, so it does not mean that the user
     * picked it. Switch those installs to the system language once, unless the
     * system itself is in Chinese.
     */
    fun migrateDefault(context: Context) {
        val prefs = Preferences(context)
        if (prefs.languageMigrated) {
            return
        }

        if (prefs.language == LEGACY_DEFAULT && resolveSystem(context) != LEGACY_DEFAULT) {
            Log.i(TAG, "Switching from the old default language to the system language")
            prefs.language = SYSTEM
        }
        prefs.languageMigrated = true
    }

    /** Applies the stored preference, which defaults to the system language. */
    fun applyStored(context: Context) = apply(context, Preferences(context).language)
}
