// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.engine

/**
 * Receives one callback per rendered frame, on the LVGL render thread.
 *
 * The delta is the real frame time in milliseconds, measured on the same
 * monotonic clock that paces the render loop, so motion driven from it is
 * frame-rate independent: a hand advancing by `deltaMs` sweeps at the same speed
 * at 60 Hz and at 120 Hz.
 *
 * The callback runs on the render thread and is on the path that draws the next
 * frame, so it must return promptly. Switch to the UI thread before touching
 * Android views.
 *
 * ```kotlin
 * LvglEngine.instance.setFrameCallback { deltaMs ->
 *     LvglUi.updateNode(1000, "second", rotationDeg = seconds * 6f)
 * }
 * ```
 *
 * @breadcrumb BC-040
 */
fun interface LvglFrameCallback {
    /**
     * @param deltaMs milliseconds since the previous frame. Never zero and
     *   clamped to 100 ms, so a long stall cannot make motion jump.
     */
    fun onFrame(deltaMs: Float)
}
