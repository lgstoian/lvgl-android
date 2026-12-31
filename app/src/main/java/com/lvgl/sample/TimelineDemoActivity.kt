// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.navigation.LvglNavigation

/** Hosts [TimelineDemoScreen]: canvas groups animated by a native timeline. */
class TimelineDemoActivity : LvglActivity() {

    override fun onCreateLvgl() {
        SamplePerf.maybeStart(this)
        LvglNavigation.pushScreen("Timeline demo")
        TimelineDemoScreen.register(this)
        setLvglScreen(TimelineDemoScreen.SCREEN_ID)
    }

    override fun onDestroy() {
        TimelineDemoScreen.unregister()
        super.onDestroy()
    }
}
