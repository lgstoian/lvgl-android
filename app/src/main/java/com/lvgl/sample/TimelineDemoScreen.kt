// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.lvgl.android.accessibility.LvglAccessibilityHelper
import com.lvgl.android.ui.LvglAnimProperty
import com.lvgl.android.ui.LvglButtonStyle
import com.lvgl.android.ui.LvglEasing
import com.lvgl.android.ui.LvglPaint
import com.lvgl.android.ui.LvglTrack
import com.lvgl.android.ui.LvglTimeline
import com.lvgl.android.ui.LvglUi
import com.lvgl.android.ui.LvglUiEvent
import com.lvgl.android.ui.LvglUiListener

/**
 * Shows the two pieces added for animated assemblies: transformable canvas
 * groups and a native timeline.
 *
 * The dice are groups of shapes (body plus a result face) in a canvas; one
 * [LvglTimeline] per roll moves every die, and the toolkit interpolates it on
 * the LVGL render thread. The app is called once when the timeline ends (or is
 * cancelled), never per frame. The count buttons roll 1, 10 or 40 dice, which is
 * also how the demo is measured (see docs/performance.md).
 *
 * @breadcrumb BC-049
 * @breadcrumb BC-050
 */
object TimelineDemoScreen {

    /** App-defined screen id; built-in screens occupy `0..7`. */
    const val SCREEN_ID = 1005

    private const val ID_STATUS = "status"
    private const val ID_ROLL_1 = "roll_1"
    private const val ID_ROLL_10 = "roll_10"
    private const val ID_ROLL_40 = "roll_40"
    private const val ID_CANCEL = "cancel"
    private const val ID_CANVAS = "dice"
    private const val ID_DIE_PREFIX = "die_"
    private const val ID_FACE_SUFFIX = "_face"
    private const val ID_TAG_PREFIX = "roll-"

    /** Dice per row and the cell size in dp; the canvas is 3 x 14 cells. */
    private const val COLUMNS = 3
    private const val CELL_DP = 100
    private const val DIE_DP = 60f
    private const val DIE_OFFSET_DP = 20f
    private const val MAX_DICE = 40
    private const val ROWS = (MAX_DICE + COLUMNS - 1) / COLUMNS

    private const val BODY_COLOR = 0xE9E2D6
    private const val PIP_COLOR = 0x2B2B2B

    private var ends = 0
    private var cancels = 0
    private var tags = 0

    fun register(context: Context) {
        /* The registry is process-wide: hold the application context. */
        val appContext = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        ends = 0
        cancels = 0

        LvglUi.listener = LvglUiListener { screenId, event ->
            if (screenId != SCREEN_ID) return@LvglUiListener
            when (event) {
                is LvglUiEvent.AnimationEnd -> {
                    ends++
                    val text = landedText(appContext)
                    setStatus(text)
                    main.post { LvglAccessibilityHelper.announce(appContext, text) }
                }
                is LvglUiEvent.AnimationCancelled -> {
                    cancels++
                    setStatus(landedText(appContext))
                }
                else -> Unit
            }
        }

        LvglUi.registerScreen(
            SCREEN_ID,
            title = appContext.getString(R.string.timeline_demo_title),
        ) {
            column(fill = true, gapDp = 8, padDp = 12) {
                label(appContext.getString(R.string.timeline_heading), sizeDp = 18)
                label(appContext.getString(R.string.timeline_hint), sizeDp = 12)
                row(gapDp = 8) {
                    button(appContext.getString(R.string.timeline_roll_1), id = ID_ROLL_1) {
                        roll(appContext, 1)
                    }
                    button(appContext.getString(R.string.timeline_roll_10), id = ID_ROLL_10) {
                        roll(appContext, 10)
                    }
                    button(appContext.getString(R.string.timeline_roll_40), id = ID_ROLL_40) {
                        roll(appContext, 40)
                    }
                }
                row(gapDp = 8) {
                    button(
                        appContext.getString(R.string.timeline_cancel),
                        style = LvglButtonStyle.TONAL,
                        id = ID_CANCEL,
                    ) {
                        LvglUi.cancelAnimations(SCREEN_ID)
                    }
                }
                label(readyText(appContext), sizeDp = 13, id = ID_STATUS)

                canvas(
                    widthDp = CELL_DP * COLUMNS,
                    heightDp = CELL_DP * ROWS,
                    id = ID_CANVAS,
                ) {
                    for (i in 0 until MAX_DICE) {
                        val column = i % COLUMNS
                        val row = i / COLUMNS
                        group(
                            x = column * CELL_DP + DIE_OFFSET_DP,
                            y = row * CELL_DP + DIE_OFFSET_DP,
                            widthDp = DIE_DP,
                            heightDp = DIE_DP,
                            id = dieId(i),
                        ) {
                            rect(
                                x = 0f,
                                y = 0f,
                                width = DIE_DP,
                                height = DIE_DP,
                                radius = 12f,
                                fill = LvglPaint.Solid(BODY_COLOR),
                            )
                            group(
                                x = 0f,
                                y = 0f,
                                widthDp = DIE_DP,
                                heightDp = DIE_DP,
                                id = faceId(i),
                                visible = false,
                            ) {
                                circle(18f, 18f, 5f, fill = LvglPaint.Solid(PIP_COLOR))
                                circle(30f, 30f, 5f, fill = LvglPaint.Solid(PIP_COLOR))
                                circle(42f, 42f, 5f, fill = LvglPaint.Solid(PIP_COLOR))
                            }
                        }
                    }
                }
            }
        }
    }

    fun unregister() {
        LvglUi.listener = null
        LvglUi.unregisterScreen(SCREEN_ID)
    }

    private fun dieId(index: Int): String = ID_DIE_PREFIX + index

    private fun faceId(index: Int): String = ID_DIE_PREFIX + index + ID_FACE_SUFFIX

    /** Builds one timeline for [count] dice; every die keeps its own cell. */
    private fun buildTimeline(count: Int, tag: String): LvglTimeline {
        val tracks = ArrayList<LvglTrack>(count * 6)
        for (i in 0 until count) {
            val die = dieId(i)
            val stagger = (i % 7) * 18
            val spin = 420 + (i % 5) * 30
            val land = stagger + spin
            /* Tumble: spin, shrink inside the cell and hop. */
            tracks += LvglTrack(die, LvglAnimProperty.ROTATION, 0f, 180f, stagger, spin, LvglEasing.OUT_CUBIC)
            tracks += LvglTrack(die, LvglAnimProperty.SCALE, 1f, 0.84f, stagger, 150, LvglEasing.OUT_CUBIC)
            tracks += LvglTrack(die, LvglAnimProperty.TRANSLATE_Y, 0f, -8f, stagger, 140, LvglEasing.OUT_QUAD)
            tracks += LvglTrack(die, LvglAnimProperty.TRANSLATE_Y, -8f, 0f, stagger + 140, 260, LvglEasing.OUT_BOUNCE)
            /* Landing: grow back with a small overshoot and reveal the pips. */
            tracks += LvglTrack(die, LvglAnimProperty.SCALE, 0.84f, 1f, land, 240, LvglEasing.OUT_BACK)
            tracks += LvglTrack(faceId(i), LvglAnimProperty.VISIBILITY, 0f, 1f, land, 0)
        }
        val duration = (tracks.maxOfOrNull { it.startMs + it.durationMs } ?: 0) + 40
        return LvglTimeline(tag = tag, tracks = tracks, durationMs = duration)
    }

    private fun roll(appContext: Context, count: Int) {
        ends = 0
        cancels = 0
        tags++
        LvglUi.playAnimation(SCREEN_ID, buildTimeline(count, ID_TAG_PREFIX + tags))
        setStatus(appContext.getString(R.string.timeline_rolling, count))
    }

    private fun readyText(appContext: Context): String = appContext.getString(R.string.timeline_ready)

    private fun landedText(appContext: Context): String =
        appContext.getString(R.string.timeline_landed, ends, cancels)

    private fun setStatus(text: String) {
        LvglUi.updateNode(SCREEN_ID, ID_STATUS, text = text)
    }
}
