// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.example.lvglapp

import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.navigation.LvglNavigation

/**
 * Minimal LVGL activity.
 *
 * The whole screen is declared in [HomeScreen] with the Kotlin UI builder, so
 * the strings live in `strings.xml` and the tree re-themes with the system.
 * Do not call `setContentView()` from an [LvglActivity] subclass.
 */
class MainActivity : LvglActivity() {

    override fun onCreateLvgl() {
        LvglNavigation.setMainActivity(this)
        LvglNavigation.pushScreen("Home")
        HomeScreen.register(this)
        setLvglScreen(HomeScreen.SCREEN_ID)
    }

    override fun onDestroy() {
        // The screen registry is process-wide: unregister it or the tree and
        // its callbacks outlive the activity.
        HomeScreen.unregister()
        super.onDestroy()
    }
}
