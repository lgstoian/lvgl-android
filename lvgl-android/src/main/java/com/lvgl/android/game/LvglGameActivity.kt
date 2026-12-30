// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.game

import android.os.Bundle
import android.util.Log
import com.lvgl.android.activity.LvglActivity

/** Log tag: file-level so it does not become part of the public API. */
private const val TAG = "LvglGame"

/**
 * Base activity for game-style LVGL apps that drive their own frame loop.
 *
 * Requests the highest refresh rate available at the current resolution on
 * Android 11+, both as a display mode on the window and as a frame-rate vote on
 * the rendering surface, and applies the immersive mode inherited from
 * [LvglActivity]. Subclasses implement [onGameLoop] and call it from their own
 * loop (for example a `Handler.postDelayed` cycle) rather than relying on the
 * LVGL render thread.
 *
 * The request is advisory: the display's own refresh-rate controller decides
 * what the panel runs at, and [com.lvgl.android.motion.LvglMotionConfig] reports
 * the rate it actually chose.
 */
abstract class LvglGameActivity : LvglActivity() {

    /**
     * Desired frames per second, clamped to the 30..144 range on assignment.
     *
     * The value is advisory: it does not change the display mode by itself.
     */
    var targetFps: Int = 60
        set(value) {
            field = value.coerceIn(30, 144)
        }

    public override var immersiveMode: Boolean = true

    /**
     * Advances the game by one frame.
     *
     * @param deltaMs elapsed time in milliseconds since the previous call.
     */
    abstract fun onGameLoop(deltaMs: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupFrameRate()
    }

    override fun onResume() {
        super.onResume()
        /* Re-vote on every resume: the display mode and the surface vote are
         * both dropped when the activity loses the foreground, and a game that
         * comes back from a dialog would otherwise run at the panel default. */
        setupFrameRate()
    }

    private fun setupFrameRate() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            /* Context.getDisplay() replaces the deprecated
             * WindowManager.getDefaultDisplay() on API 30+. */
            val display = this.display ?: return
            val current = display.mode
            /* Pick the highest refresh rate among modes that keep the current
             * resolution; switching resolution would force a surface rebuild. */
            val bestMode = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth &&
                          it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            if (bestMode.modeId != current.modeId) {
                val layoutParams = window.attributes
                layoutParams.preferredDisplayModeId = bestMode.modeId
                window.attributes = layoutParams
            }
            /* The rendering layer has its own vote: without it the compositor
             * can keep the panel at its default even though the window asked
             * for a higher mode. @breadcrumb BC-044 */
            Log.d(TAG, "refresh request: display mode ${bestMode.modeId} at " +
                "${bestMode.refreshRate}Hz (current mode ${current.modeId} at ${current.refreshRate}Hz)")
            lvglSurfaceView?.setPreferredFrameRate(bestMode.refreshRate)
        }
    }

    /**
     * Locks the activity to [orientation].
     *
     * @param orientation an [android.content.pm.ActivityInfo] orientation constant.
     */
    fun lockOrientation(orientation: Int) {
        requestedOrientation = orientation
    }

    /** Clears any orientation lock, letting the system rotate freely. */
    fun unlockOrientation() {
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}


