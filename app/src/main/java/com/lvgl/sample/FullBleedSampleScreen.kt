// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.content.Context
import com.lvgl.android.ui.LvglUi

/**
 * The full-bleed sample: a screen registered with `fullBleed = true`, so the
 * status bar and the app bar are dropped and the content is centred on both
 * axes.
 *
 * Deliberately contains no `canvas`: the capability under test is the chrome-less
 * layout, not drawing. [DrawingSampleScreen] proves the drawing side, and it
 * happens to be full-bleed too - this screen is what proves the two are
 * independent.
 */
object FullBleedSampleScreen {

    /** App screen id; the built-in screens occupy `0..7`, app screens start at 1000. */
    const val SCREEN_ID = 1004

    /** Declares the screen. Safe to call more than once (it replaces the tree). */
    fun register(context: Context) {
        val appContext = context.applicationContext
        LvglUi.registerScreen(
            SCREEN_ID,
            title = appContext.getString(R.string.fullbleed_title),
            showBack = true,
            fullBleed = true,
        ) {
            column(gapDp = 12, padDp = 0) {
                label(appContext.getString(R.string.fullbleed_headline), sizeDp = 34)
                label(appContext.getString(R.string.fullbleed_body), sizeDp = 15)
                divider()
                label(appContext.getString(R.string.fullbleed_note), sizeDp = 13)
            }
        }
    }
}
