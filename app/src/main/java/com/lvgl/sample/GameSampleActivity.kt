// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.os.Handler
import android.os.Looper
import com.lvgl.android.game.LvglGameActivity
import com.lvgl.android.navigation.LvglNavigation
import com.lvgl.android.perf.LvglPerformanceMonitor

/**
 * Demonstrates [LvglGameActivity] and the native game screen.
 *
 * The screen itself (target, score, hit testing) is rendered and updated by the
 * native UI kit in `demo_ui.cpp`; this activity supplies the vsync-aware frame
 * loop that a real game would use for its own simulation. The loop interval is
 * derived from [targetFps].
 *
 * The loop does **not** feed [LvglPerformanceMonitor]: the engine's native frame
 * bridge already does that on the render thread, once per rendered frame.
 * Calling the sink from this UI-thread loop as well would count
 * `postDelayed` ticks instead of frames, and would double-count on any screen
 * that also installs a frame callback.
 */
class GameSampleActivity : LvglGameActivity() {

    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            onGameLoop(frameIntervalMs())
            handler.postDelayed(this, frameIntervalMs())
        }
    }

    private fun frameIntervalMs(): Long = (1000L / targetFps).coerceAtLeast(1L)

    override fun onCreateLvgl() {
        LvglNavigation.pushScreen("GameSample")
        targetFps = 60
        immersiveMode = true
        setLvglScreen(5)
    }

    override fun onResume() {
        super.onResume()
        LvglPerformanceMonitor.start()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        LvglPerformanceMonitor.stop()
    }

    override fun onGameLoop(deltaMs: Long) {
        /* A real game would advance its simulation here. The LVGL render thread
         * already drives the UI; the native game screen handles input. */
    }
}
