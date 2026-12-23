/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.settings

import android.net.Uri
import android.os.Bundle
import android.text.Selection
import android.text.Spannable
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.pixelupdater.pixelupdater.LogLocation
import com.github.pixelupdater.pixelupdater.R
import com.github.pixelupdater.pixelupdater.databinding.FragmentLogsBinding
import com.github.pixelupdater.pixelupdater.databinding.HomeRowBinding
import com.github.pixelupdater.pixelupdater.view.GroupedCards
import com.github.pixelupdater.pixelupdater.view.HeaderController
import com.github.pixelupdater.pixelupdater.view.IconTone
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import com.github.pixelupdater.pixelupdater.view.Haptics

/**
 * Logs page: one tab per log the updater writes, plus an "All" tab that lists
 * every log file. Export and clear come from the top bar, which calls
 * [exportLog] / [clearLog].
 *
 * Every log is shown in a selectable monospace [android.widget.TextView], so a
 * long press starts text selection with the system copy toolbar.
 */
class LogsFragment : Fragment() {
    private var _binding: FragmentLogsBinding? = null
    private val binding get() = _binding!!

    private var tab = Tab.CHECK

    /** Log opened from the "All" list; null when a tab shows its own log. */
    private var detail: File? = null

    /** Scroll offset to re-apply once the log text is loaded after a page switch. */
    private var pendingScroll = -1

    /** Files shown by the "All" list, also used by "export everything". */
    private var files: List<File> = emptyList()

    // "All" sits on the right, like the reference UI; the page still opens on
    // the check log, which is the one people come here for.
    private enum class Tab(val file: String?) {
        CHECK("check.log"),
        MAGISK("magisk.log"),
        INSTALL("install.log"),
        ALL(null),
    }

    private val adapter = LogAdapter { file -> openDetail(file) }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeDetail()
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        uri ?: return@registerForActivityResult
        writeExport(uri)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentLogsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        pendingScroll = savedInstanceState?.getInt(STATE_SCROLL, -1)?.takeIf { it > 0 } ?: -1
        for (title in listOf(
            getString(R.string.logs_tab_check),
            getString(R.string.logs_tab_magisk),
            getString(R.string.logs_tab_install),
            getString(R.string.logs_tab_all),
        )) {
            binding.logTabs.addTab(binding.logTabs.newTab().setText(title))
        }

        binding.logTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                this@LogsFragment.tab = Tab.entries[tab.position]
                detail = null
                render(scrollToEnd = true)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) {
                if (detail != null) {
                    closeDetail()
                } else {
                    render(scrollToEnd = false)
                }
            }
        })

        binding.logTabs.getTabAt(Tab.CHECK.ordinal)?.select()

        binding.logList.layoutManager = LinearLayoutManager(requireContext())
        binding.logList.adapter = adapter
        binding.logText.setTextIsSelectable(true)
        binding.logBack.setOnClickListener {
            Haptics.light(it)
            closeDetail()
        }

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        render()

        // Keep the text in sync while a job is writing to the file, and keep the
        // list in sync with files appearing and disappearing.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    delay(REFRESH_MS)
                    // The page stays alive while another one is on screen; do not
                    // keep reading the log files for nothing.
                    if (!isHidden) {
                        render(scrollToEnd = false)
                    }
                }
            }
        }

        // No big title on this page: the small one is always shown.
        HeaderController(requireActivity(), hasLargeTitle = false)
            .bind(getString(R.string.page_logs))
    }

    /** Export the log that is on screen, or every log when the list is showing. */
    fun exportLog() {
        if (exportTargets().isEmpty()) {
            Toast.makeText(requireContext(), R.string.logs_export_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val opened = detail
        val name = when {
            opened != null -> getString(
                R.string.logs_export_filename,
                opened.nameWithoutExtension,
            )

            tab != Tab.ALL -> getString(R.string.logs_export_filename, tab.name.lowercase())

            else -> getString(R.string.logs_export_all_filename)
        }

        exportLauncher.launch(name)
    }

    /** Clear the log that is on screen, or every log when the list is showing. */
    fun clearLog() {
        val opened = detail

        when {
            opened != null -> confirmClear(
                title = getString(R.string.logs_clear),
                message = getString(R.string.logs_clear_one_message, opened.name),
            ) {
                delete(listOf(opened))
                closeDetail()
            }

            tab != Tab.ALL -> delete(listOf(logFile(tab)))

            else -> confirmClear(
                title = getString(R.string.logs_clear_all),
                message = getString(R.string.logs_clear_all_message),
            ) {
                delete(files.ifEmpty { logFiles() })
            }
        }
    }

    private fun render(scrollToEnd: Boolean = false) {
        val binding = _binding ?: return

        val opened = detail
        val listMode = tab == Tab.ALL && opened == null

        binding.logScroll.visibility = if (listMode) View.GONE else View.VISIBLE
        binding.logList.visibility = if (listMode) View.VISIBLE else View.GONE
        binding.logDetailHeader.visibility = if (opened != null) View.VISIBLE else View.GONE
        binding.logDetailName.text = opened?.name.orEmpty()
        backCallback.isEnabled = opened != null && !isHidden

        if (listMode) {
            refreshList()
        } else {
            loadText(opened ?: logFile(tab), scrollToEnd)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)

        if (!hidden) {
            // Catch up with whatever the job wrote while another page was up.
            render(scrollToEnd = false)
        }
    }

    private fun openDetail(file: File) {
        detail = file
        render(scrollToEnd = true)
    }

    private fun closeDetail() {
        if (detail == null) {
            return
        }

        detail = null
        render()
    }

    private fun refreshList() {
        val context = context ?: return

        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { logFiles() }

            val binding = _binding ?: return@launch
            val unchanged = list.map { it.name to it.length() } ==
                    files.map { it.name to it.length() }
            files = list

            if (!unchanged) {
                adapter.submit(list)
            }

            binding.logListEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.logList.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun loadText(file: File, scrollToEnd: Boolean) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("")
            }

            val binding = _binding ?: return@launch

            // Never replace the text while the user is dragging a selection, and
            // never rewrite identical text (that would drop the selection too).
            // A selectable TextView always carries a collapsed selection (or a
            // cursor), so only a real range counts.
            if (binding.logText.hasTextSelection()) {
                return@launch
            }

            val shown = binding.logText.text

            if (shown.isNotEmpty() && shown.toString() == text) {
                return@launch
            }

            val atBottom = !binding.logScroll.canScrollVertically(1)
            binding.logText.text = text.ifEmpty { getString(R.string.logs_empty) }

            // Coming back to this page at the offset it was left at: the text is
            // only available now, so re-apply that offset instead of jumping to
            // the bottom.
            val restored = pendingScroll
            if (restored >= 0) {
                pendingScroll = -1
                binding.logScroll.post { _binding?.logScroll?.scrollTo(0, restored) }
                return@launch
            }

            if (scrollToEnd || atBottom) {
                binding.logScroll.post {
                    _binding?.logScroll?.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }

    private fun writeExport(uri: Uri) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val text = buildExportText()

                    requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray())
                    } ?: error("No output stream")

                    true
                }.getOrDefault(false)
            }

            Toast.makeText(
                requireContext(),
                if (ok) R.string.logs_export else R.string.logs_cleared_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /** Logs the export/clear actions apply to: the open one, the tab's, or all. */
    private fun exportTargets(): List<File> {
        val opened = detail
        val targets = when {
            opened != null -> listOf(opened)
            tab != Tab.ALL -> listOf(logFile(tab))
            else -> files.ifEmpty { logFiles() }
        }

        return targets.filter { it.exists() && it.length() > 0 }
    }

    private fun buildExportText(): String {
        val targets = exportTargets()

        if (targets.isEmpty()) {
            return ""
        }

        if (targets.size == 1) {
            return runCatching { targets.first().readText() }.getOrDefault("")
        }

        return buildString {
            for (file in targets) {
                append("===== ")
                append(file.name)
                append(" =====\n")
                append(runCatching { file.readText() }.getOrDefault(""))
                append("\n\n")
            }
        }
    }

    private fun confirmClear(title: String, message: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(R.string.dialog_action_cancel, null)
            .setPositiveButton(R.string.dialog_action_ok) { _, _ -> action() }
            .show()
    }

    private fun delete(targets: List<File>) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                targets.all { !it.exists() || it.delete() }
            }

            if (_binding == null) {
                return@launch
            }

            render()
            Toast.makeText(
                requireContext(),
                if (ok) R.string.logs_cleared else R.string.logs_cleared_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun TextView.hasTextSelection(): Boolean {
        val text = text as? Spannable ?: return false
        val start = text.getSpanStart(Selection.SELECTION_START)
        val end = text.getSpanStart(Selection.SELECTION_END)

        return start >= 0 && end >= 0 && start != end
    }

    private fun logFiles(): List<File> = runCatching {
        LogLocation.directory(requireContext())
            .listFiles { file -> file.isFile && file.name.endsWith(LOG_SUFFIX) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }.getOrDefault(emptyList())

    private fun logFile(tab: Tab): File =
        LogLocation.file(requireContext(), requireNotNull(tab.file))

    private fun displayName(file: File): String = when (file.name) {
        "check.log" -> getString(R.string.logs_tab_check)
        "magisk.log" -> getString(R.string.logs_tab_magisk)
        "install.log" -> getString(R.string.logs_tab_install)
        "revert.log" -> getString(R.string.logs_name_revert)
        "switch_slot.log" -> getString(R.string.logs_name_switch_slot)
        "no_root.log" -> getString(R.string.logs_name_no_root)
        "reboot.log" -> getString(R.string.logs_name_reboot)
        "crash.log" -> getString(R.string.logs_name_crash)
        else -> file.name
    }

    private fun sizeLabel(bytes: Long): String =
        Formatter.formatShortFileSize(requireContext(), bytes)

    /** Date and time in the language of the app, not of the process. */
    private fun timeLabel(file: File): String {
        val locale = resources.configuration.locales[0]

        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
            .format(Date(file.lastModified()))
    }

    private inner class LogAdapter(
        private val onClick: (File) -> Unit,
    ) : RecyclerView.Adapter<LogAdapter.Holder>() {
        private val items = mutableListOf<File>()

        fun submit(list: List<File>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(
                HomeRowBinding.inflate(
                    LayoutInflater.from(parent.context), parent, false,
                ),
            )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val file = items[position]
            val binding = holder.binding

            binding.rowIcon.setImageResource(R.drawable.ic_logs)
            binding.rowTitle.text = displayName(file)
            binding.rowSummary.text = getString(
                R.string.logs_row_summary,
                sizeLabel(file.length()),
                timeLabel(file),
            )
            binding.rowAction.visibility = View.GONE
            IconTone.SECONDARY.applyTo(binding.rowIcon)

            binding.rowCard.shapeAppearanceModel = GroupedCards.shape(
                resources.displayMetrics.density,
                isFirst = position == 0,
                isLast = position == items.lastIndex,
            )

            binding.root.setOnClickListener {
                Haptics.light(it)
                onClick(file)
            }
        }

        override fun getItemCount(): Int = items.size

        inner class Holder(val binding: HomeRowBinding) : RecyclerView.ViewHolder(binding.root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        _binding?.logScroll?.let { outState.putInt(STATE_SCROLL, it.scrollY) }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val REFRESH_MS = 1500L
        private const val STATE_SCROLL = "log_scroll_y"
        private const val LOG_SUFFIX = ".log"
    }
}
