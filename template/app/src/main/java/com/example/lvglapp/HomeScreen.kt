// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.example.lvglapp

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.lvgl.android.engine.LvglEngine
import com.lvgl.android.ui.LvglUi

/**
 * The app's home screen, declared with the [LvglUi] DSL.
 *
 * A tree like this is serialised to JSON once and rendered by the framework's
 * native Material 3 kit, so the screen follows the system theme and the layout
 * lint without writing any C++. Node callbacks run on the LVGL render thread;
 * anything that touches Android (starting an activity) must hop to the main
 * thread first.
 */
object HomeScreen {

    /** App-defined screen id; built-in screens occupy `0..7`. */
    const val SCREEN_ID = 1000

    fun register(context: Context) {
        /* Hold the application context: the registry is process-wide, so an
         * activity reference here would outlive the activity. */
        val appContext = context.applicationContext
        LvglUi.registerScreen(
            SCREEN_ID,
            title = appContext.getString(R.string.home_title),
        ) {
            column {
                label(appContext.getString(R.string.home_title), sizeDp = 22)
                label(appContext.getString(R.string.home_body), sizeDp = 13)
                spacer(16)
                button(appContext.getString(R.string.open_licenses), fillWidth = true) {
                    val intent = Intent(appContext, LicensesActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    Handler(Looper.getMainLooper()).post { appContext.startActivity(intent) }
                }
            }
        }
        LvglEngine.instance.setStatusText(appContext.getString(R.string.home_status))
    }

    fun unregister() {
        LvglUi.unregisterScreen(SCREEN_ID)
        LvglEngine.instance.setStatusText("")
    }
}
