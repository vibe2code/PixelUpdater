/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.view

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.View
import androidx.core.view.ViewCompat
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import com.github.pixelupdater.pixelupdater.Preferences
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import kotlin.math.roundToInt

/**
 * Draws the preference list as Material 3 grouped cards: every
 * [PreferenceCategory] renders as one rounded container with its rows stacked
 * inside it, while the category title itself sits above the card.
 *
 * Group membership is taken from the preference that the adapter binds for a
 * given position, so it always matches what is actually on screen (invisible
 * preferences and nested groups included).
 *
 * The same geometry is used by [applyCardShape] to give every row a ripple that
 * follows its card instead of the plain rectangle `selectableItemBackground`
 * would paint inside it.
 */
class GroupedPreferenceDecoration(
    private val density: Float,
) : RecyclerView.ItemDecoration() {

    constructor(fragment: androidx.preference.PreferenceFragmentCompat) :
            this(fragment.resources.displayMetrics.density)

    private class Group(
        val isHeader: Boolean,
        val isFirst: Boolean,
        val isLast: Boolean,
        val isCard: Boolean = true,
        val isSpacer: Boolean = false,
        val isTopLevel: Boolean = false,
    )

    private val sideInset = (16 * density).toInt()
    private val groupGap = (12 * density).toInt()
    private val headerTopGap = (10 * density).toInt()
    private val headerBottomGap = (2 * density).toInt()
    private val cornerRadius = GroupedCards.OUTER_CORNER_DP * density
    // Rows of one group sit 2dp apart: the outer corners of the group are large,
    // the corners that face a neighbouring row are small, and the hairline between
    // the two is the window background showing through.
    private val rowGap = (2 * density).toInt()
    private val innerCornerRadius = GroupedCards.INNER_CORNER_DP * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val radii = FloatArray(8)
    private val path = Path()

    private fun groupFor(adapter: PreferenceGroupAdapter, position: Int): Group? {
        if (position !in 0 until adapter.itemCount) {
            return null
        }

        val preference = try {
            adapter.getItem(position)
        } catch (_: IndexOutOfBoundsException) {
            return null
        } ?: return null

        // The big title row is full-bleed and carries its own padding.
        if (preference.key == Preferences.PREF_HEADER_TITLE) {
            return Group(isHeader = true, isFirst = false, isLast = false, isSpacer = true)
        }

        if (preference is PreferenceCategory) {
            return Group(isHeader = true, isFirst = false, isLast = false)
        }

        // The status card brings its own rounded MaterialCardView.
        if (preference.key == Preferences.PREF_STATUS_CARD) {
            return Group(isHeader = false, isFirst = true, isLast = true, isCard = false)
        }

        val group: PreferenceGroup = preference.parent ?: return Group(false, true, true)
        val visible = (0 until group.preferenceCount)
            .mapNotNull { group.getPreference(it) }
            .filter { it.isVisible }

        val index = visible.indexOfFirst { it === preference }
        if (index < 0) {
            return Group(false, true, true)
        }

        // A category heading inside the same parent starts a new card, so a row
        // that sits next to one is the first/last row of its own group. Without
        // this, rows that live directly in the root screen (the two root status
        // rows) never counted as last and kept their bottom corners at 4dp.
        val startsGroup = index == 0 || visible[index - 1] is PreferenceCategory
        val endsGroup = index == visible.lastIndex || visible[index + 1] is PreferenceCategory

        return Group(
            isHeader = false,
            isFirst = startsGroup,
            isLast = endsGroup,
            // A row that is not inside a PreferenceCategory has no title above
            // it, so it needs its own gap from whatever sits above the list.
            isTopLevel = group !is PreferenceCategory,
        )
    }

    /**
     * Replaces the row background with a ripple clipped to the card shape.
     *
     * `androidx.preference` installs `selectableItemBackground` (a plain
     * rectangle) as every row's background while binding, which shows up as a
     * square highlight inside the rounded card - very visible on touch. Call
     * this right after `super.onBindViewHolder()` so it always wins.
     */
    fun applyCardShape(adapter: PreferenceGroupAdapter, position: Int, view: View) {
        val group = groupFor(adapter, position) ?: return
        if (group.isHeader || group.isSpacer || !group.isCard) {
            return
        }

        // Same geometry the card is drawn with.
        val shape = GroupedCards.shape(density, group.isFirst, group.isLast)

        val mask = MaterialShapeDrawable(shape).apply {
            fillColor = ColorStateList.valueOf(Color.WHITE)
        }

        val ripple = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface)
        val rippleColor = ColorStateList.valueOf(
            Color.argb(
                (0.12f * 255).roundToInt(),
                Color.red(ripple),
                Color.green(ripple),
                Color.blue(ripple),
            )
        )

        ViewCompat.setBackground(view, RippleDrawable(rippleColor, null, mask))
    }

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        val adapter = parent.adapter as? PreferenceGroupAdapter ?: return
        val group = groupFor(adapter, parent.getChildAdapterPosition(view)) ?: return

        if (group.isSpacer) {
            outRect.set(0, 0, 0, 0)
            return
        }

        outRect.left = sideInset
        outRect.right = sideInset

        if (group.isHeader) {
            // The header layout carries its own 16dp side padding, which puts the
            // title exactly at the card's left edge.
            outRect.left = 0
            outRect.right = 0
            outRect.top = headerTopGap
            outRect.bottom = headerBottomGap
            return
        }

        outRect.top = 0
        // Every row is its own card, so leave a hairline gap between them and a
        // larger gap between groups.
        outRect.bottom = if (group.isLast) groupGap else rowGap

        if (!group.isCard) {
            outRect.top = (8 * density).toInt()
        }

        if (group.isTopLevel && group.isFirst) {
            outRect.top = groupGap
        }
    }

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val adapter = parent.adapter as? PreferenceGroupAdapter ?: return

        paint.color = MaterialColors.getColor(
            parent,
            // Cards sit on top of the (surfaceContainer) window background: in light mode
            // they must read as near-white, in dark mode as a lighter grey - that is
            // exactly the surfaceBright role (tone 98 / 24). The container* ladder goes
            // the other way in light mode and made the cards darker than the background.
            com.google.android.material.R.attr.colorSurfaceBright,
        )

        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i) ?: continue
            val group = groupFor(adapter, parent.getChildAdapterPosition(child)) ?: continue
            if (group.isHeader || group.isSpacer || !group.isCard) {
                continue
            }

            rect.set(
                child.left.toFloat(),
                child.top.toFloat(),
                child.right.toFloat(),
                child.bottom.toFloat(),
            )

            // Grouped cards: large outer corners, small ones where a row faces its
            // neighbour, with a 2dp gap between rows.
            val topRadius = if (group.isFirst) cornerRadius else innerCornerRadius
            val bottomRadius = if (group.isLast) cornerRadius else innerCornerRadius
            radii[0] = topRadius
            radii[1] = topRadius
            radii[2] = topRadius
            radii[3] = topRadius
            radii[4] = bottomRadius
            radii[5] = bottomRadius
            radii[6] = bottomRadius
            radii[7] = bottomRadius

            path.reset()
            path.addRoundRect(rect, radii, Path.Direction.CW)
            canvas.drawPath(path, paint)
        }
    }
}
