/*
 * SPDX-FileCopyrightText: 2025 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.preference.ListPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import com.github.pixelupdater.pixelupdater.R
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.max

/**
 * Shows a list preference's options as a small dropdown right where the row was
 * tapped.
 *
 * The default list preference opens a centred dialog, which hides the row the
 * choice belongs to. This keeps the choice next to the finger that made it: the
 * panel is only as wide as its longest option and both its left edge and its top
 * edge start at the touch point, pulled back only as far as needed to stay on
 * screen. The option that is currently set gets a filled pill, inset from the
 * panel edge, with a check mark.
 */
object PreferenceDropdown {
    private const val CORNER_DP = 20f
    private const val HIGHLIGHT_CORNER_DP = 16f
    private const val HIGHLIGHT_INSET_DP = 4f
    private const val MARGIN_DP = 8f

    /** Room around the panel for its shadow to fall into. */
    private const val SHADOW_SIDE_DP = 12f
    private const val SHADOW_TOP_DP = 10f
    private const val SHADOW_BOTTOM_DP = 16f
    private const val SHADOW_ELEVATION_DP = 6f

    /** The menu starts smaller than this and grows out of the finger. */
    private const val START_SCALE = 0.80f
    private const val OVERSHOOT_SCALE = 1.07f
    private const val RISE_MS = 130L
    private const val SETTLE_MS = 140L

    /** Returns false when the preference cannot be shown as a dropdown. */
    fun show(
        fragment: PreferenceFragmentCompat,
        preference: ListPreference,
        touchX: Float,
        touchY: Float,
    ): Boolean {
        val entries = preference.entries ?: return false
        val values = preference.entryValues ?: return false
        if (entries.isEmpty() || entries.size != values.size) {
            return false
        }

        val listView = fragment.listView ?: return false
        val adapter = listView.adapter as? PreferenceGroupAdapter ?: return false
        val position = adapter.getPreferenceAdapterPosition(preference)
        if (position < 0) {
            return false
        }
        val anchor = listView.findViewHolderForAdapterPosition(position)?.itemView ?: return false

        val context = fragment.requireContext()
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val corner = CORNER_DP * density
        val margin = (MARGIN_DP * density).toInt()
        val current = values.indexOfFirst { it.toString() == preference.value }
        val inflater = LayoutInflater.from(context)

        val size = measure(inflater, entries, corner, metrics.widthPixels - 2 * margin)

        val padSide = (SHADOW_SIDE_DP * density).toInt()
        val padTop = (SHADOW_TOP_DP * density).toInt()
        val padBottom = (SHADOW_BOTTOM_DP * density).toInt()

        val panel = ListView(context).apply {
            divider = null
            dividerHeight = 0
            isVerticalScrollBarEnabled = false
            background = container(context, corner)
            // The shadow is the view's own, so it grows with the panel instead of
            // sitting at full size behind a scaling one.
            elevation = SHADOW_ELEVATION_DP * density
            this.adapter = object : BaseAdapter() {
                override fun getCount(): Int = entries.size

                override fun getItem(position: Int): Any = entries[position]

                override fun getItemId(position: Int): Long = position.toLong()

                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = convertView ?: inflater.inflate(R.layout.popup_list_item, parent, false)
                    val text = row.findViewById<TextView>(R.id.popup_item_text)
                    val check = row.findViewById<ImageView>(R.id.popup_item_check)
                    val selected = position == current
                    val textColor = MaterialColors.getColor(
                        row,
                        if (selected) com.google.android.material.R.attr.colorOnPrimaryContainer
                        else com.google.android.material.R.attr.colorOnSurface,
                    )

                    text.text = entries[position]
                    text.setTextColor(textColor)
                    check.visibility = if (selected) View.VISIBLE else View.INVISIBLE
                    ImageViewCompat.setImageTintList(check, ColorStateList.valueOf(textColor))
                    row.background = itemBackground(context, position, entries.size, corner, selected)
                    return row
                }
            }
        }

        // The window is the panel plus a margin for the shadow to fall into; the
        // margin is larger below than above, so the shadow reads heavier at the
        // bottom.
        val content = FrameLayout(context).apply {
            setPadding(padSide, padTop, padSide, padBottom)
            clipChildren = false
            clipToPadding = false
            addView(panel, FrameLayout.LayoutParams(size.x, size.y))
        }

        val windowWidth = size.x + 2 * padSide
        val windowHeight = size.y + padTop + padBottom

        val popup = PopupWindow(content, windowWidth, windowHeight, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 0f
        }

        // Place both edges at the finger, then pull the panel back inside the
        // screen.
        val anchorLocation = IntArray(2)
        anchor.getLocationOnScreen(anchorLocation)

        val left = if (touchX > 0f) {
            touchX.toInt()
        } else {
            anchorLocation[0] + (anchor.width - size.x) / 2
        }.coerceIn(
            padSide + margin,
            (metrics.widthPixels - size.x - padSide - margin).coerceAtLeast(padSide + margin)
        )

        val top = if (touchY > 0f) {
            touchY.toInt()
        } else {
            anchorLocation[1] + anchor.height
        }.coerceIn(
            padTop + margin,
            (metrics.heightPixels - size.y - padBottom - margin).coerceAtLeast(padTop + margin)
        )

        panel.setOnItemClickListener { _, _, index, _ ->
            popup.dismiss()

            val value = values[index].toString()
            // Setting the value directly would skip the change listener, which is
            // what applies the language and reschedules the checks.
            if (value != preference.value && preference.callChangeListener(value)) {
                preference.value = value
            }
        }

        Haptics.heavy(anchor)
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, left - padSide, top - padTop)

        // Grow out of the finger, run past full size, then settle back into it.
        // The pivot is measured against the window, not the view: the view has
        // not been laid out yet, so its width and height are still zero here.
        content.alpha = 0f
        content.scaleX = START_SCALE
        content.scaleY = START_SCALE
        content.pivotX = (if (touchX > 0f) touchX - (left - padSide) else windowWidth / 2f)
            .coerceIn(0f, windowWidth.toFloat())
        content.pivotY = (if (touchY > 0f) touchY - (top - padTop) else 0f)
            .coerceIn(0f, windowHeight.toFloat())

        // One animator: two animate() chains would cancel each other and could
        // leave the panel half transparent.
        content.animate()
            .alpha(1f)
            .scaleX(OVERSHOOT_SCALE)
            .scaleY(OVERSHOOT_SCALE)
            .setDuration(RISE_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                content.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(SETTLE_MS)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
            .start()

        return true
    }

    /**
     * The panel is as wide as its widest option and as tall as its rows, so both
     * edges can be placed before it is shown.
     */
    private fun measure(
        inflater: LayoutInflater,
        entries: Array<CharSequence>,
        corner: Float,
        maxWidth: Int,
    ): android.graphics.Point {
        // AT_MOST instead of UNSPECIFIED: an option wider than the screen has to
        // wrap, otherwise the panel keeps the single-line height and clips it.
        val widthSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        var width = 0
        var height = 0

        for (entry in entries) {
            val row = inflater.inflate(R.layout.popup_list_item, null, false)
            row.findViewById<TextView>(R.id.popup_item_text).text = entry
            row.background = itemBackground(row.context, 0, entries.size, corner, selected = false)
            row.measure(widthSpec, heightSpec)
            width = max(width, row.measuredWidth)
            height = max(height, row.measuredHeight)
        }

        return android.graphics.Point(width.coerceAtMost(maxWidth), height * entries.size)
    }

    /** The rounded fill the options sit on: no outline, only the shadow. */
    private fun container(context: Context, corner: Float): Drawable =
        MaterialShapeDrawable(
            ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, corner)
                .build()
        ).apply {
            fillColor = ColorStateList.valueOf(
                MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorSurfaceContainerHigh,
                    Color.TRANSPARENT,
                )
            )
        }

    /**
     * Every row ripples inside the panel's rounded corners. The selected row also
     * gets a filled pill that sits inside the panel instead of covering it edge
     * to edge.
     */
    private fun itemBackground(
        context: Context,
        position: Int,
        count: Int,
        corner: Float,
        selected: Boolean,
    ): Drawable {
        val top = if (position == 0) corner else 0f
        val bottom = if (position == count - 1) corner else 0f

        val shape = ShapeAppearanceModel.builder()
            .setTopLeftCorner(CornerFamily.ROUNDED, top)
            .setTopRightCorner(CornerFamily.ROUNDED, top)
            .setBottomLeftCorner(CornerFamily.ROUNDED, bottom)
            .setBottomRightCorner(CornerFamily.ROUNDED, bottom)
            .build()

        val density = context.resources.displayMetrics.density
        val inset = (HIGHLIGHT_INSET_DP * density).toInt()

        val content: Drawable = if (selected) {
            val pill = ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, HIGHLIGHT_CORNER_DP * density)
                .build()

            InsetDrawable(
                MaterialShapeDrawable(pill).apply {
                    fillColor = ColorStateList.valueOf(
                        MaterialColors.getColor(
                            context,
                            com.google.android.material.R.attr.colorPrimaryContainer,
                            Color.TRANSPARENT,
                        )
                    )
                },
                inset,
                inset,
                inset,
                inset,
            )
        } else {
            ColorDrawable(Color.TRANSPARENT)
        }

        val mask = MaterialShapeDrawable(shape).apply {
            fillColor = ColorStateList.valueOf(Color.WHITE)
        }

        val onSurface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurface,
            Color.GRAY,
        )

        return RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(onSurface, 0x1F)),
            content,
            mask,
        )
    }
}
