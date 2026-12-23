/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.view

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.github.pixelupdater.pixelupdater.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.github.pixelupdater.pixelupdater.view.Haptics

/**
 * A status row built on the normal preference layout: [title] and [summary] are
 * bound by `Preference` itself because the layout uses the framework's
 * `android:id/title` and `android:id/summary` ids.
 *
 * On top of that it can show one extra state line ([rootValue], red when
 * [rootError] is set) and a trailing text button ([actionLabel] / [onAction]).
 */
class StatusRowPreference(context: Context, attrs: AttributeSet) :
    Preference(context, attrs) {

    /** Extra line under the summary; hidden when null or empty. */
    var rootValue: CharSequence? = null
        set(value) {
            field = value
            notifyChanged()
        }

    var rootError: Boolean = false
        set(value) {
            field = value
            notifyChanged()
        }

    var actionLabel: CharSequence? = null
        set(value) {
            field = value
            notifyChanged()
        }

    var onAction: (() -> Unit)? = null

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)

        // androidx greys out the title of a row that cannot be selected, but these
        // rows are not disabled, they just have nothing to open.
        (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0)
        )

        val state = holder.findViewById(R.id.row_state) as? TextView
        if (state != null) {
            state.text = rootValue
            state.visibility = if (rootValue.isNullOrEmpty()) View.GONE else View.VISIBLE
            state.setTextColor(stateColor())
        }

        val button = holder.findViewById(R.id.status_action) as? MaterialButton ?: return
        val label = actionLabel

        if (label.isNullOrEmpty()) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
            return
        }

        button.visibility = View.VISIBLE
        button.text = label
        button.setOnClickListener {
            Haptics.light(it)
            onAction?.invoke()
        }
    }

    @ColorInt
    private fun stateColor(): Int = MaterialColors.getColor(
        context,
        if (rootError) androidx.appcompat.R.attr.colorError
        else com.google.android.material.R.attr.colorOnSurfaceVariant,
        0,
    )
}
