// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.engine.LvglEngine
import com.lvgl.android.engine.LvglFrameCallback
import com.lvgl.android.ui.LvglUi
import kotlin.math.roundToInt

/**
 * Hosts the drawing sample: a full-bleed app screen whose hand is swept from
 * the render-thread frame callback.
 *
 * The callback is installed once and cleared in [onDestroy]. The native side
 * keeps a single bridge for the process; [LvglEngine.setFrameCallback] only
 * swaps the app listener, so a screen does not have to keep re-registering.
 *
 * @breadcrumb BC-039
 * @breadcrumb BC-040
 */
class DrawingSampleActivity : LvglActivity() {

    /** One revolution every 12 s. */
    private var angleDeg = 0f
    private var elapsedMs = 0f
    private var shownSecond = -1

    private val frameCallback = LvglFrameCallback { deltaMs ->
        angleDeg = (angleDeg + deltaMs * 0.0833f) % 360f
        elapsedMs += deltaMs

        /* The hand rotates every frame; that is what the frame callback is for.
         *
         * The readout is text inside the canvas, and a text change repaints the
         * canvas's whole layer (a 320 dp dial took ~17 ms per repaint here, which
         * halved the frame rate). Update it at a realistic 1 Hz instead of every
         * frame - the same advice a real watch face needs. */
        LvglUi.updateNode(
            DrawingSampleScreen.SCREEN_ID,
            DrawingSampleScreen.ID_HAND,
            rotationDeg = angleDeg,
        )
        val second = (elapsedMs / 1000f).toInt() % 60
        if (second != shownSecond) {
            shownSecond = second
            LvglUi.updateNode(
                DrawingSampleScreen.SCREEN_ID,
                DrawingSampleScreen.ID_VALUE,
                text = getString(R.string.drawing_seconds, second),
            )
        }
    }

    override fun onCreateLvgl() {
        SamplePerf.maybeStart(this)
        DrawingSampleScreen.register(this)
        setLvglScreen(DrawingSampleScreen.SCREEN_ID)
        LvglEngine.instance.setFrameCallback(frameCallback)
    }

    override fun onDestroy() {
        /* The screen registry is process-wide: drop the tree so it cannot
         * outlive this activity's frame callback. */
        LvglEngine.instance.setFrameCallback(null)
        LvglUi.unregisterScreen(DrawingSampleScreen.SCREEN_ID)
        super.onDestroy()
    }
}
