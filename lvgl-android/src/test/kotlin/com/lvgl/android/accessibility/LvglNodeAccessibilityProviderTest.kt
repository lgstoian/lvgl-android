// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.accessibility

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.lvgl.android.ui.LvglUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Behavioural tests for the TalkBack virtual-node bridge.
 *
 * The DSL declares label, button, switch, slider, progress, arc and dropdown;
 * divider and spacer are decoration and must be flattened away.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LvglNodeAccessibilityProviderTest {

    private lateinit var provider: LvglNodeAccessibilityProvider
    private var buttonClicks = 0

    @Before
    fun setUp() {
        LvglUi.listener = null
        LvglUi.unregisterScreen(SCREEN_ID)
        buttonClicks = 0
        LvglUi.registerScreen(SCREEN_ID) {
            column {
                label("Title")
                button("Tap") { buttonClicks++ }
                toggle(true)
                slider(40, 0, 100)
                progress(50)
                arc(70)
                dropdown(listOf("A", "B"), 0)
                divider()
                spacer(4)
            }
        }
        val context = RuntimeEnvironment.getApplication()
        provider = LvglNodeAccessibilityProvider(context, View(context)) { SCREEN_ID }
        provider.attach()
        idle()
    }

    @After
    fun tearDown() {
        provider.detach()
        idle()
        LvglUi.unregisterScreen(SCREEN_ID)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun hostExposesOneVirtualChildPerSemanticNode() {
        val host = provider.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)
        assertNotNull(host)
        /* label, button, switch, slider, progress, arc, dropdown. */
        assertEquals(7, host!!.childCount)
    }

    @Test
    fun virtualNodesMirrorTheTreeInOrder() {
        assertEquals("Title", provider.createAccessibilityNodeInfo(1)?.text)
        assertEquals("Tap", provider.createAccessibilityNodeInfo(2)?.text)
        assertEquals("Slider", provider.createAccessibilityNodeInfo(4)?.text)
        assertEquals("Dropdown, A", provider.createAccessibilityNodeInfo(7)?.text)
        assertNull("decoration has no virtual node", provider.createAccessibilityNodeInfo(8))
    }

    @Test
    fun clickOnButtonDispatchesTheNodeCallback() {
        assertTrue(provider.performAction(2, AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals(1, buttonClicks)
    }

    @Test
    fun clickTogglesCheckableState() {
        val before = provider.createAccessibilityNodeInfo(3)?.isChecked
        assertTrue(provider.performAction(3, AccessibilityNodeInfo.ACTION_CLICK, null))
        val after = provider.createAccessibilityNodeInfo(3)?.isChecked
        assertEquals(before == true, after == false)
    }

    @Test
    fun unsupportedActionsAndUnknownNodesReportFailure() {
        assertFalse(provider.performAction(2, 0x7FFF_FFFF, null))
        assertFalse(provider.performAction(999, AccessibilityNodeInfo.ACTION_CLICK, null))
        /* A label is not interactive. */
        assertFalse(provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null))
    }

    @Test
    fun setProgressClampsToTheSliderRange() {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 150)
        }
        assertTrue(
            provider.performAction(
                4,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                args,
            )
        )
        assertEquals(100f, provider.createAccessibilityNodeInfo(4)?.rangeInfo?.current ?: -1f, 0f)
    }

    @Test
    fun accessibilityFocusIsTrackedSeparately() {
        assertTrue(
            provider.performAction(2, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        )
        assertEquals(
            "Tap",
            provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text
        )
        /* Input focus is a different concept and was not set. */
        assertNull(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
    }

    private companion object {
        const val SCREEN_ID = 1000
    }
}
