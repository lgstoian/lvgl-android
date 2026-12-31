// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.accessibility

import android.app.Activity
import android.view.accessibility.AccessibilityManager

import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Announcing to a device with no accessibility service must be a no-op.
 *
 * From API 35 the platform throws `IllegalStateException("Accessibility off.
 * Did you forget to check that?")` from `AccessibilityManager` when an event is
 * sent with accessibility disabled, which took down the sample app on the first
 * timeline completion. [BC-053]
 *
 * @breadcrumb BC-053
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LvglScreenReaderTest {

    private fun activity(): Activity =
        Robolectric.buildActivity(Activity::class.java).setup().get()

    @Test
    fun announceWithAccessibilityOffDoesNotThrow() {
        val activity = activity()
        val manager = activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(false)
        assertFalse(manager.isEnabled)
        LvglScreenReader.announce(activity, "Landed: 1 ended, 0 cancelled")
    }

    @Test
    fun announceWithAccessibilityOnDoesNotThrow() {
        val activity = activity()
        val manager = activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        LvglScreenReader.announce(activity, "Landed: 1 ended, 0 cancelled")
    }

    @Test
    fun accessibilityManagerAnnounceWithAccessibilityOffDoesNotThrow() {
        val activity = activity()
        val manager = activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(false)
        LvglAccessibilityManager(activity).announce("Rolled 10 dice")
    }
}
