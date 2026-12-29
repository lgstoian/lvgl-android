// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.ui.LvglUi

/** Hosts the chrome-less sample screen; see [FullBleedSampleScreen]. */
class FullBleedSampleActivity : LvglActivity() {

    override fun onCreateLvgl() {
        SamplePerf.maybeStart(this)
        FullBleedSampleScreen.register(this)
        setLvglScreen(FullBleedSampleScreen.SCREEN_ID)
    }

    override fun onDestroy() {
        /* The screen registry is process-wide; drop the tree with the activity. */
        LvglUi.unregisterScreen(FullBleedSampleScreen.SCREEN_ID)
        super.onDestroy()
    }
}
