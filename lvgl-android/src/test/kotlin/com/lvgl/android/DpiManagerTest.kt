// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android

import com.lvgl.android.config.DpiManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Behavioural tests for [DpiManager]. The previous version only asserted that
 * an enum constant equals its own name and that Android framework constants
 * have their known values, so every DpiManager method could be deleted and the
 * suite stayed green.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class DpiManagerTest {

    private lateinit var manager: DpiManager

    @Before
    fun setUp() {
        manager = DpiManager(RuntimeEnvironment.getApplication())
    }

    @Test
    fun densityIsReadFromTheConfiguration() {
        assertEquals(320, manager.getDpi())
        assertEquals(2.0f, manager.getDensity(), 0f)
    }

    @Test
    fun dpAndPxConvertBothWays() {
        assertEquals(32, manager.dpToPx(16f))
        assertEquals(16f, manager.pxToDp(32f), 0.01f)
        /* Whole pixels are rounded, not truncated: 1.3 dp at density 2 = 2.6 px. */
        assertEquals(3, manager.dpToPx(1.3f))
    }

    @Test
    fun spHonoursTheUserFontScale() {
        val metrics = RuntimeEnvironment.getApplication().resources.displayMetrics
        assertEquals((10f * metrics.scaledDensity).toInt(), manager.spToPx(10f))
        assertEquals(10f, manager.pxToSp(10f * metrics.scaledDensity), 0.01f)
    }

    @Test
    fun screenSizeIsReportedInDp() {
        assertEquals(411f, manager.getScreenWidthDp(), 1f)
        assertEquals(891f, manager.getScreenHeightDp(), 1f)
        assertEquals(822, manager.getScreenWidthPx())
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun portraitIsDetected() {
        assertTrue(manager.isPortrait())
        assertFalse(manager.isLandscape())
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xhdpi")
    fun landscapeIsDetected() {
        assertTrue(manager.isLandscape())
        assertFalse(manager.isPortrait())
    }

    @Test
    @Config(qualifiers = "sw479dp-w479dp-h800dp-xhdpi")
    fun below480IsSmall() {
        assertEquals(DpiManager.ScreenSize.SMALL, manager.getSizeCategory())
    }

    @Test
    @Config(qualifiers = "sw480dp-w480dp-h800dp-xhdpi")
    fun at480IsMedium() {
        assertEquals(DpiManager.ScreenSize.MEDIUM, manager.getSizeCategory())
    }

    @Test
    @Config(qualifiers = "sw599dp-w599dp-h800dp-xhdpi")
    fun below600IsStillMedium() {
        assertEquals(DpiManager.ScreenSize.MEDIUM, manager.getSizeCategory())
    }

    @Test
    @Config(qualifiers = "sw600dp-w600dp-h800dp-xhdpi")
    fun at600IsLarge() {
        assertEquals(DpiManager.ScreenSize.LARGE, manager.getSizeCategory())
    }

    @Test
    @Config(qualifiers = "sw720dp-w720dp-h1000dp-xhdpi")
    fun at720IsExtraLarge() {
        assertEquals(DpiManager.ScreenSize.EXTRA_LARGE, manager.getSizeCategory())
    }
}
