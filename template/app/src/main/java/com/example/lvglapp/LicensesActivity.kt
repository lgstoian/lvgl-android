// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.example.lvglapp

import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.navigation.LvglNavigation
import com.lvgl.android.ui.LvglUi

/**
 * Open-source notices.
 *
 * Google Play requires apps that ship open-source software to make the
 * applicable licences available inside the app. The screen is a normal
 * [LvglActivity] screen, so it re-themes like the rest of the app; edit
 * `licenses_text` in `strings.xml` whenever a dependency changes.
 */
class LicensesActivity : LvglActivity() {

    override fun onCreateLvgl() {
        LvglNavigation.pushScreen("Licences")
        LvglUi.registerScreen(SCREEN_ID, title = getString(R.string.licenses_title), showBack = true) {
            column {
                label(getString(R.string.licenses_text), sizeDp = 12)
            }
        }
        setLvglScreen(SCREEN_ID)
    }

    override fun onDestroy() {
        LvglUi.unregisterScreen(SCREEN_ID)
        super.onDestroy()
    }

    companion object {
        /** App-defined screen id; built-in screens occupy `0..7`. */
        const val SCREEN_ID = 1001
    }
}
