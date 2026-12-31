// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.sample

import android.content.Intent
import android.os.Bundle
import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.navigation.LvglNavigation

/**
 * App entry point. Renders the device dashboard in LVGL - no native Android views.
 *
 * Rules (see ai-context.md):
 *  - LvglActivity subclasses must NOT call setContentView().
 *  - Switch LVGL content via the engine, not by replacing the surface.
 *
 * This sample is the reference app for the developer toolkit (template/ and the
 * com.lvgl.android.app scaffolding plugin). @breadcrumb BC-032
 */
class MainActivity : LvglActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Register the screen-to-activity map for LVGL dashboard navigation
        // before the base activity wires up its navigator (which needs the resolver).
        LvglActivity.screenResolver = { screenId ->
            when (screenId) {
                1 -> WidgetShowcaseActivity::class.java
                2 -> LayoutShowcaseActivity::class.java
                3 -> InteractiveDemoActivity::class.java
                4 -> CameraSampleActivity::class.java
                5 -> GameSampleActivity::class.java
                6 -> LauncherSampleActivity::class.java
                7 -> com.lvgl.sample.showcase.DemoShowcaseActivity::class.java
                1000 -> AppDemoActivity::class.java
                1001 -> LicensesActivity::class.java
                1002 -> HybridSampleActivity::class.java
                1003 -> DrawingSampleActivity::class.java
                1004 -> FullBleedSampleActivity::class.java
                1005 -> TimelineDemoActivity::class.java
                else -> null
            }
        }
        super.onCreate(savedInstanceState)
    }

    override fun onCreateLvgl() {
        LvglNavigation.setMainActivity(this)

        /* Dynamic harness hook: sample activities are not exported, so shell
         * `am start` cannot reach them directly. The exported entry point
         * launches them with an internal explicit Intent instead, which keeps
         * the real per-activity lifecycle under test. Screen ids reuse the
         * existing resolver, so there is only one screen-to-activity mapping. */
        /* Measurement run: `--ez PERF true` starts the monitor for the dashboard
         * and is forwarded to the delegated activity, which starts it again
         * around its own screen. */
        SamplePerf.maybeStart(this)

        val smokeScreen = intent.getIntExtra(EXTRA_SMOKE_SCREEN, 0)
        if (smokeScreen != 0) {
            val target = LvglActivity.screenResolver?.invoke(smokeScreen)
            if (target != null) {
                /* Claim the dashboard screen before delegating. Without this
                 * the smoke branch owns NO_SCREEN, so onResume after a hardware
                 * Back from the child leaves the child's screen on the shared
                 * display. The harness still starts the real target activity. */
                setLvglScreen(DASHBOARD_SCREEN)
                startActivity(
                    Intent(this, target).putExtra(
                        SamplePerf.EXTRA_PERF,
                        SamplePerf.isRequested(this),
                    )
                )
                return
            }
        }

        LvglNavigation.pushScreen("Dashboard")
        setLvglScreen(0)
    }

    companion object {
        const val EXTRA_SMOKE_SCREEN = "SMOKE_SCREEN"
        private const val DASHBOARD_SCREEN = 0
    }
}
