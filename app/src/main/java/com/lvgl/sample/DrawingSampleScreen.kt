// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.content.Context
import com.lvgl.android.ui.LvglPaint
import com.lvgl.android.ui.LvglTextAlign
import com.lvgl.android.ui.LvglUi
import kotlin.math.cos
import kotlin.math.sin

/**
 * The drawing sample: a dial drawn entirely with the DSL's canvas primitives.
 *
 * It exists to prove the DSL can draw, not to look like any particular watch:
 * a gradient disc, twelve tick marks, a hand rotated about the dial centre and
 * a value read out below. The hand is swept from
 * [com.lvgl.android.engine.LvglEngine.setFrameCallback], so the motion is
 * frame-rate independent and phase-aligned with the frame it animates.
 *
 * The screen is registered `fullBleed = true`, so it also exercises the
 * chrome-less path.
 *
 * @breadcrumb BC-039
 * @breadcrumb BC-040
 */
object DrawingSampleScreen {

    /** App screen id; the built-in screens occupy `0..7`. */
    const val SCREEN_ID = 1003

    /** The rotating hand; [com.lvgl.android.engine.LvglEngine.setFrameCallback]
     * drives its `rotationDeg`. */
    const val ID_HAND = "hand"

    /** The readout below the dial. */
    const val ID_VALUE = "value"

    /** Dial geometry, in canvas dp. */
    private const val ID_DIAL = "dial"
    private const val SIZE = 320f
    private const val CENTRE = SIZE / 2f
    private const val FACE_RADIUS = 150f
    private const val TICK_INNER = 118f
    private const val TICK_OUTER = 138f

    /** Declares the screen. Safe to call more than once (it replaces the tree). */
    fun register(context: Context) {
        val appContext = context.applicationContext
        LvglUi.registerScreen(
            SCREEN_ID,
            title = appContext.getString(R.string.drawing_title),
            showBack = true,
            fullBleed = true,
        ) {
            canvas(widthDp = SIZE.toInt(), heightDp = SIZE.toInt(), id = ID_DIAL) {
                // Dial face: a radial gradient so the centre reads as lit.
                circle(
                    CENTRE, CENTRE, FACE_RADIUS,
                    fill = LvglPaint.Radial(
                        0x2A3140, 0x12151C, CENTRE, CENTRE - 40f, FACE_RADIUS,
                    ),
                )
                // Twelve tick marks, one per hour.
                for (i in 0 until 12) {
                    val angle = Math.toRadians(i * 30.0)
                    val sin = sin(angle).toFloat()
                    val cos = cos(angle).toFloat()
                    line(
                        CENTRE + TICK_INNER * sin, CENTRE - TICK_INNER * cos,
                        CENTRE + TICK_OUTER * sin, CENTRE - TICK_OUTER * cos,
                        widthDp = 2f, color = 0x8A93A6, rounded = true,
                    )
                }
                // A gauge arc under the hand, so the sample exercises `arc`
                // as well as the filled shapes.
                arc(
                    CENTRE, CENTRE, 100f, 135f, 270f,
                    widthDp = 6f, color = 0x4FC3F7, rounded = true,
                )
                // The hand: a kite from the tip to just past the centre, with a
                // chrome facet from a linear gradient. The pivot is the dial
                // centre, so `rotationDeg` sweeps it like a real hand.
                polygon(
                    points = listOf(
                        CENTRE, 40f,
                        CENTRE + 7f, CENTRE,
                        CENTRE, CENTRE + 14f,
                        CENTRE - 7f, CENTRE,
                    ),
                    fill = LvglPaint.Linear(
                        0xF2F4F8, 0x8A8A8A, CENTRE, 40f, CENTRE, CENTRE + 14f,
                    ),
                    pivotX = CENTRE, pivotY = CENTRE,
                    id = ID_HAND,
                )
                // Hub.
                circle(CENTRE, CENTRE, 9f, fill = LvglPaint.Solid(0xE8E8E8))
                // Readout.
                text(
                    "0", CENTRE - 60f, CENTRE + 60f,
                    sizeDp = 28, color = 0xE8E8E8,
                    align = LvglTextAlign.CENTER, widthDp = 120,
                    id = ID_VALUE,
                )
            }
        }
    }
}
