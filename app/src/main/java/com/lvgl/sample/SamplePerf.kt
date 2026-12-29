// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.app.Activity
import com.lvgl.android.perf.LvglPerformanceMonitor

/**
 * Sample-only measurement switch.
 *
 * The harness starts a screen with
 * `am start -n com.lvgl.sample/.MainActivity --ei SMOKE_SCREEN 1003 --ez PERF true`,
 * and every measured activity calls [maybeStart]. [LvglPerformanceMonitor] is a
 * debug aid: it logs one `LvglPerfMon` line per completed second, which is the
 * method documented in `docs/performance.md`.
 *
 * The framework never reads this extra; an app would call
 * `LvglPerformanceMonitor.start()` from its own startup path instead.
 */
internal object SamplePerf {

    /** Intent extra that enables the monitor for this run. */
    const val EXTRA_PERF = "PERF"

    fun isRequested(activity: Activity): Boolean =
        activity.intent?.getBooleanExtra(EXTRA_PERF, false) == true

    fun maybeStart(activity: Activity) {
        if (isRequested(activity)) LvglPerformanceMonitor.start()
    }
}
