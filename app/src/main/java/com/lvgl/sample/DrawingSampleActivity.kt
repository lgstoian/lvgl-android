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
 * The frame callback is installed once, outside the callback, and cleared in
 * [onDestroy]; re-registering it every frame would churn a JNI global reference
 * per frame.
 *
 * @breadcrumb BC-039
 * @breadcrumb BC-040
 */
class DrawingSampleActivity : LvglActivity() {

    /** Degrees swept per second; one revolution every 12 s. */
    private var angleDeg = 0f

    private val frameCallback = LvglFrameCallback { deltaMs ->
        angleDeg = (angleDeg + deltaMs * 0.0833f) % 360f
        LvglUi.updateNode(
            DrawingSampleScreen.SCREEN_ID,
            DrawingSampleScreen.ID_HAND,
            rotationDeg = angleDeg,
        )
        LvglUi.updateNode(
            DrawingSampleScreen.SCREEN_ID,
            DrawingSampleScreen.ID_VALUE,
            text = getString(R.string.drawing_angle, angleDeg.roundToInt()),
        )
    }

    override fun onCreateLvgl() {
        DrawingSampleScreen.register(this)
        setLvglScreen(DrawingSampleScreen.SCREEN_ID)
        LvglEngine.instance.setFrameCallback(frameCallback)
    }

    override fun onDestroy() {
        LvglEngine.instance.setFrameCallback(null)
        super.onDestroy()
    }
}
