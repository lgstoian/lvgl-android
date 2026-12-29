// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.lvgl.android.ui.LvglPaint
import com.lvgl.android.ui.LvglTextAlign
import com.lvgl.android.ui.LvglUi

/**
 * The App Demo screen, declared entirely in Kotlin with the [LvglUi] DSL.
 *
 * Keeping the tree out of the activity also keeps user-visible strings in
 * `strings.xml` (the hard rule) and node ids in one place.
 */
object AppDemoScreen {

    /** App-defined screen id; built-in screens occupy `0..7`. */
    const val SCREEN_ID = 1000

    private const val ID_COUNTER = "counter"
    private const val ID_TAP = "tap"
    private const val ID_SLIDER = "slider"
    private const val ID_SLIDER_VALUE = "slider_value"
    private const val ID_WIFI = "wifi"
    private const val ID_NOTIFICATIONS = "notif"
    private const val ID_DROPDOWN = "dropdown"
    private const val ID_DROPDOWN_VALUE = "dropdown_value"
    private const val ID_DRAWING = "drawing"
    private const val ID_DRAWING_HAND = "drawing_hand"

    /** Declares the screen; safe to call more than once (it replaces the tree). */
    fun register(context: Context) {
        var taps = 0
        /* The registry is process-wide: hold the application context, never the
         * activity, in callbacks that live until unregisterScreen(). */
        val appContext = context.applicationContext

        LvglUi.registerScreen(SCREEN_ID, title = appContext.getString(R.string.app_demo_title)) {
            column {
                label(appContext.getString(R.string.app_demo_heading), sizeDp = 20)
                label(appContext.getString(R.string.app_demo_body), sizeDp = 13)
                spacer(8)

                column(card = true) {
                    label(appContext.getString(R.string.app_demo_button_section), sizeDp = 12)
                    label(appContext.getString(R.string.app_demo_taps, 0), sizeDp = 18, id = ID_COUNTER)
                    spacer(4)
                    button(appContext.getString(R.string.app_demo_tap), fillWidth = true, id = ID_TAP) {
                        taps++
                        LvglUi.updateNode(
                            SCREEN_ID, ID_COUNTER,
                            text = appContext.getString(R.string.app_demo_taps, taps)
                        )
                    }
                }
                spacer(8)

                column(card = true) {
                    label(appContext.getString(R.string.app_demo_slider_section), sizeDp = 12)
                    label(
                        appContext.getString(R.string.app_demo_value, 40),
                        sizeDp = 18,
                        id = ID_SLIDER_VALUE
                    )
                    spacer(4)
                    slider(40, 0, 100, id = ID_SLIDER) { value ->
                        LvglUi.updateNode(
                            SCREEN_ID, ID_SLIDER_VALUE,
                            text = appContext.getString(R.string.app_demo_value, value)
                        )
                    }
                }
                spacer(8)

                column(card = true) {
                    label(appContext.getString(R.string.app_demo_toggles_section), sizeDp = 12)
                    spacer(4)
                    toggle(true, id = ID_WIFI) { }
                    checkbox(
                        appContext.getString(R.string.app_demo_notifications),
                        false,
                        id = ID_NOTIFICATIONS
                    ) { }
                }
                spacer(8)

                column(card = true) {
                    label(appContext.getString(R.string.app_demo_dropdown_section), sizeDp = 12)
                    spacer(4)
                    dropdown(
                        listOf(
                            appContext.getString(R.string.app_demo_option_a),
                            appContext.getString(R.string.app_demo_option_b),
                            appContext.getString(R.string.app_demo_option_c)
                        ),
                        0,
                        id = ID_DROPDOWN
                    ) { index ->
                        LvglUi.updateNode(
                            SCREEN_ID, ID_DROPDOWN_VALUE,
                            text = appContext.getString(R.string.app_demo_option, index + 1)
                        )
                    }
                    spacer(4)
                    label(appContext.getString(R.string.app_demo_option, 1), sizeDp = 14,
                          id = ID_DROPDOWN_VALUE)
                }
                spacer(8)

                column(card = true) {
                    label(appContext.getString(R.string.app_demo_gauges_section), sizeDp = 12)
                    spacer(8)
                    progress(65, 100)
                    spacer(8)
                    arc(80, 100)
                }
                spacer(8)

                /* Drawing shapes: the DSL's canvas proves a screen can be a
                 * drawing, not only a stack of Material controls. */
                column(card = true) {
                    label(appContext.getString(R.string.app_demo_drawing_section), sizeDp = 12)
                    spacer(4)
                    canvas(widthDp = 260, heightDp = 150, id = ID_DRAWING) {
                        circle(
                            130f, 75f, 62f,
                            fill = LvglPaint.Radial(0x8FBF6A, 0x4A6B2A, 130f, 55f, 62f),
                        )
                        polygon(
                            points = listOf(130f, 22f, 137f, 75f, 130f, 88f, 123f, 75f),
                            fill = LvglPaint.Linear(0xE8E8E8, 0x8A8A8A, 130f, 22f, 130f, 88f),
                            pivotX = 130f, pivotY = 75f,
                            id = ID_DRAWING_HAND,
                        )
                        circle(130f, 75f, 7f, fill = LvglPaint.Solid(0xE8E8E8))
                        text(
                            appContext.getString(R.string.app_demo_drawing_caption),
                            10f, 118f, sizeDp = 13, color = 0xE8E8E8,
                            align = LvglTextAlign.CENTER, widthDp = 240,
                        )
                    }
                }
                spacer(8)

                button(appContext.getString(R.string.app_demo_licenses), fillWidth = true) {
                    /* Node callbacks run on the LVGL thread; Android work must
                     * hop to the main thread. */
                    val intent = Intent(appContext, LicensesActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    Handler(Looper.getMainLooper()).post {
                        appContext.startActivity(intent)
                    }
                }
            }
        }
    }
}
