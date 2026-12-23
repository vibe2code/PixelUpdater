/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.view

import android.content.res.ColorStateList
import android.widget.ImageView
import androidx.annotation.AttrRes
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * Geometry shared by every list of cards in the app: large corners on the
 * outside of a group, small ones where two rows meet.
 */
object GroupedCards {
    const val OUTER_CORNER_DP = 20f
    const val INNER_CORNER_DP = 4f

    fun shape(density: Float, isFirst: Boolean, isLast: Boolean): ShapeAppearanceModel {
        val top = (if (isFirst) OUTER_CORNER_DP else INNER_CORNER_DP) * density
        val bottom = (if (isLast) OUTER_CORNER_DP else INNER_CORNER_DP) * density

        return ShapeAppearanceModel.builder()
            .setTopLeftCornerSize(top)
            .setTopRightCornerSize(top)
            .setBottomRightCornerSize(bottom)
            .setBottomLeftCornerSize(bottom)
            .build()
    }
}

/** Tonal colour pair for the round container behind a row icon. */
enum class IconTone(@param:AttrRes val container: Int, @param:AttrRes val content: Int) {
    PRIMARY(
        com.google.android.material.R.attr.colorPrimaryContainer,
        com.google.android.material.R.attr.colorOnPrimaryContainer,
    ),
    SECONDARY(
        com.google.android.material.R.attr.colorSecondaryContainer,
        com.google.android.material.R.attr.colorOnSecondaryContainer,
    ),
    TERTIARY(
        com.google.android.material.R.attr.colorTertiaryContainer,
        com.google.android.material.R.attr.colorOnTertiaryContainer,
    );

    fun applyTo(icon: ImageView) {
        icon.backgroundTintList =
            ColorStateList.valueOf(MaterialColors.getColor(icon, container))
        icon.imageTintList =
            ColorStateList.valueOf(MaterialColors.getColor(icon, content))
    }
}
