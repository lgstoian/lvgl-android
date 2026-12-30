// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dynamic palette derives on-colours from the wallpaper's accent, so a
 * brown or orange accent must not inherit the baseline violet pair.
 */
class MaterialPaletteTest {

    @Test
    fun onColourContrastsWithEveryAccent() {
        // Real accents observed on the test devices plus deliberately awkward
        // ones (very light, very dark, mid-tone).
        val accents = listOf(
            0xFFB07C4F.toInt(), // warm brown (Z2465N wallpaper)
            0xFF7C9CBF.toInt(), // blue (F22Pro wallpaper)
            0xFFF5C542.toInt(), // light yellow
            0xFF1A237E.toInt(), // deep blue
            0xFF8BC34A.toInt(), // light green
            0xFF9C27B0.toInt(), // mid purple
        )
        accents.forEach { accent ->
            val ink = MaterialPalette.contrastingInk(accent)
            val ratio = MaterialPalette.contrastRatio(accent, ink)
            assertTrue(
                "on-colour for %06X has ratio %.2f (< 4.5)".format(accent and 0xFFFFFF, ratio),
                ratio >= 4.5,
            )
        }
    }

    @Test
    fun lightAccentGetsDarkInkAndDarkAccentGetsLightInk() {
        assertEquals(0xFF1D1B20.toInt(), MaterialPalette.contrastingInk(0xFFF5C542.toInt()))
        assertEquals(0xFFFEF7FF.toInt(), MaterialPalette.contrastingInk(0xFF1A237E.toInt()))
    }

    @Test
    fun baselinePairsStillPass() {
        listOf(
            MaterialPalette.light() to MaterialPalette.ON_PRIMARY,
            MaterialPalette.dark() to MaterialPalette.ON_PRIMARY,
        ).forEach { (palette, role) ->
            val ratio = MaterialPalette.contrastRatio(palette[role - 1], palette[role])
            assertTrue("baseline primary pair ratio %.2f".format(ratio), ratio >= 4.5)
        }
    }

    @Test
    fun surfaceVariantIsATintNotTheAccent() {
        val surface = 0xFF1C1B1F.toInt()
        val accent = 0xFF8BC34A.toInt()
        val tinted = MaterialPalette.mix(surface, accent, 0.18f)
        assertTrue(
            "a tinted surface must stay near the surface tone",
            MaterialPalette.contrastRatio(surface, tinted) < 1.6,
        )
        assertTrue(
            "a tinted surface must not be the accent itself",
            tinted != accent,
        )
    }

    @Test
    fun mixIsBounded() {
        assertEquals(0xFF101010.toInt(), MaterialPalette.mix(0xFF101010.toInt(), 0xFFFFFFFF.toInt(), 0f))
        assertEquals(0xFFFFFFFF.toInt(), MaterialPalette.mix(0xFF101010.toInt(), 0xFFFFFFFF.toInt(), 1f))
    }
}
