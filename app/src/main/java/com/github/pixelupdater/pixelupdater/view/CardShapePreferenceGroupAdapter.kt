/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.view

import android.view.View
import android.widget.ImageView
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceViewHolder

/**
 * [androidx.preference] installs `selectableItemBackground` - a plain rectangle -
 * as every row's background while binding, which paints a square highlight inside
 * the rounded cards drawn by [GroupedPreferenceDecoration]. Swap it for a ripple
 * shaped like the card right after each bind, so recycled rows stay correct too.
 */
class CardShapePreferenceGroupAdapter(
    private val preferenceGroup: PreferenceGroup,
    private val decoration: GroupedPreferenceDecoration,
) : PreferenceGroupAdapter(preferenceGroup) {

    override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)

        decoration.applyCardShape(this, position, holder.itemView)

        // androidx.preference's own layouts use text color state lists that react
        // to the disabled state. This project's row layout uses plain M3 colors, so
        // a disabled preference would look exactly like an enabled one. Dim the
        // title and the icon by hand (0.38 is the M3 disabled content alpha) and
        // leave the summary at full strength, so the red "grant root permission"
        // hint stays readable. The switch/widget dims itself: TwoStatePreference
        // calls setEnabled() on it.
        // Section headers are PreferenceCategory instances, which androidx keeps
        // disabled on purpose (they are not clickable). Dimming on !isEnabled
        // alone would tint the section titles instead of the blocked rows.
        val preference = getItem(position)
        val dimmed = preference is Preference &&
            preference !is PreferenceCategory &&
            !preference.isEnabled
        val alpha = if (dimmed) DISABLED_CONTENT_ALPHA else 1f

        holder.itemView.findViewById<View>(android.R.id.title)?.alpha = alpha
        holder.itemView.findViewById<ImageView>(android.R.id.icon)?.let { icon ->
            if (preference != null) {
                toneFor(preference).applyTo(icon)
            }
            icon.alpha = alpha
        }
    }

    /** Every section gets its own icon colour, cycling through the palette. */
    private fun toneFor(preference: Preference): IconTone {
        val section = (0 until preferenceGroup.preferenceCount)
            .indexOfFirst { preferenceGroup.getPreference(it) === preference.parent }

        return IconTone.entries[section.coerceAtLeast(0) % IconTone.entries.size]
    }

    private companion object {
        const val DISABLED_CONTENT_ALPHA = 0.38f
    }
}
