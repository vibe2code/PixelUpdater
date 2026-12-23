/*
 * SPDX-FileCopyrightText: 2022-2023 Andrew Gunnerson
 * SPDX-FileContributor: Modified by Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 * Based on BCR code.
 */

package com.github.pixelupdater.pixelupdater.settings

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import com.github.pixelupdater.pixelupdater.AppLocale
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.databinding.SettingsActivityBinding
import com.github.pixelupdater.pixelupdater.view.Haptics

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: SettingsActivityBinding

    private var pageId = R.id.page_home

    /**
     * The three pages are kept alive and merely hidden, so switching is a
     * visibility change instead of a rebuild: no re-inflation, no repeated root
     * probes and no lost scroll position. Each page refreshes what it shows in
     * `onHiddenChanged(false)`.
     */
    private val pages = mutableMapOf<Int, Fragment>()

    /** Where the current touch started, so a dropdown can open under the finger. */
    var lastTouchX = -1f
        private set
    var lastTouchY = -1f
        private set

    private var lastTouchAt = 0L

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        binding = SettingsActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.bottomNav.setOnItemSelectedListener { item ->
            Haptics.light(binding.bottomNav)
            if (item.itemId != pageId) {
                showPage(item.itemId)
            }
            true
        }

        // After a configuration change the fragment manager has already
        // restored the pages, tagged, so showPage() picks them up by tag
        // instead of adding a second copy of each.
        pageId = savedInstanceState?.getInt(STATE_PAGE, R.id.page_home) ?: pageId
        binding.bottomNav.selectedItemId = pageId
        showPage(pageId)

        binding.actionExport.setOnClickListener {
            Haptics.light(it)
            logsFragment()?.exportLog()
        }
        binding.actionClear.setOnClickListener {
            Haptics.light(it)
            logsFragment()?.clearLog()
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )

            // The header is the first row of the page; the bar itself sits above
            // it and takes the status bar inset.
            binding.toolbar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = insets.left
                topMargin = insets.top
                rightMargin = insets.right
            }

            // The navigation bar sits below the dock, so the inset goes on the
            // dock: its own background then fills the inset area instead of
            // leaving a strip of window background under it.
            binding.bottomNav.updatePadding(bottom = insets.bottom)
            binding.bottomNav.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = insets.left
                rightMargin = insets.right
            }

            // Pages keep their content clear of the system bars on the sides and
            // at the bottom; the dock already takes the bottom one.
            binding.settings.updatePadding(left = insets.left, right = insets.right)

            windowInsets
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            lastTouchX = ev.rawX
            lastTouchY = ev.rawY
            lastTouchAt = SystemClock.uptimeMillis()
        }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * Whether [lastTouchX] and [lastTouchY] still describe the gesture being
     * handled. A row activated without a touch (keyboard, accessibility) would
     * otherwise inherit the position of whatever was tapped last, minutes ago.
     */
    fun hasFreshTouch(): Boolean =
        SystemClock.uptimeMillis() - lastTouchAt <= TOUCH_FRESH_MS

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, pageId)
    }

    private fun showPage(id: Int) {
        val target = page(id)
        val current = pages[pageId]

        pageId = id

        val transaction = supportFragmentManager.beginTransaction()
            // Pages swap in place like bottom-navigation destinations; any
            // fragment animation reads as the old page unfolding into the new one.
            .setCustomAnimations(0, 0)
            .setReorderingAllowed(true)

        if (current != null && current !== target && !current.isHidden) {
            transaction.hide(current)
        }
        if (target.isAdded) {
            transaction.show(target)
        } else {
            transaction.add(R.id.settings, target, tagOf(id))
        }

        // Commit now: a queued commit would show the old page for a frame and
        // read as the tap being ignored.
        transaction.commitNow()

        applyPageHeader()
        updatePageActions()

        // Restored fragments build their views on the first layout pass, and a
        // page with a big title sets the small title to transparent when it
        // binds. Put the header back in the state this page asked for once that
        // pass is done.
        binding.root.post { applyPageHeader() }
    }

    override fun onPostResume() {
        super.onPostResume()

        // Also covers the restore path: the activity comes back with the page
        // that was on screen, and the header has to match it.
        applyPageHeader()
        updatePageActions()
    }

    /** Returns the page for [id], reusing the live one or a restored one. */
    private fun page(id: Int): Fragment = pages.getOrPut(id) {
        supportFragmentManager.findFragmentByTag(tagOf(id)) ?: when (id) {
            R.id.page_logs -> LogsFragment()
            R.id.page_settings -> SettingsFragment()
            else -> HomeFragment()
        }
    }

    private fun tagOf(id: Int): String = when (id) {
        R.id.page_logs -> TAG_LOGS
        R.id.page_settings -> TAG_SETTINGS
        else -> TAG_HOME
    }

    /**
     * Puts the current page's name in the top bar.
     *
     * The home page starts with its small title hidden, because it fades in as
     * the big title scrolls away; the other pages have no big title and show it
     * right away.
     */
    private fun applyPageHeader() {
        val title = when (pageId) {
            R.id.page_logs -> getString(R.string.page_logs)
            R.id.page_settings -> getString(R.string.page_settings)
            else -> getString(R.string.app_name)
        }

        binding.collapsedTitle.text = title
        binding.collapsedTitle.alpha = if (pageId == R.id.page_home) 0f else 1f
    }

    /** The top bar holds the logs actions; other pages have nothing there. */
    private fun updatePageActions() {
        binding.logActions.visibility =
            if (pageId == R.id.page_logs) View.VISIBLE else View.GONE
    }

    // All pages share one container, so looking the fragment up by container id
    // returns whichever page was added last instead of the logs page.
    private fun logsFragment(): LogsFragment? = pages[R.id.page_logs] as? LogsFragment

    companion object {
        private const val TOUCH_FRESH_MS = 800L
        private const val STATE_PAGE = "page"
        private const val TAG_HOME = "page_home"
        private const val TAG_LOGS = "page_logs"
        private const val TAG_SETTINGS = "page_settings"
    }
}
