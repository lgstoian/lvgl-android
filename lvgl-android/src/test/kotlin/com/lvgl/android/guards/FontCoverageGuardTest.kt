// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.guards

import com.lvgl.android.TestRepo

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The bundled Montserrat subsets only cover printable ASCII, the degree sign and
 * the bullet. A character outside that range renders as a tofu box, which is
 * what a middle dot did in RollTheD's Builder until it was replaced.
 *
 * @breadcrumb BC-052
 * @guard-rule rule=font-coverage test=FontCoverageGuardTest
 */
class FontCoverageGuardTest {

    private val repoRoot: File = TestRepo.root

    private fun texts(): List<Pair<String, String>> {
        val paths = listOf(
            "app/src/main/res/values/strings.xml",
            "template/app/src/main/res/values/strings.xml",
        )
        return paths.map { path ->
            val file = File(repoRoot, path)
            assertTrue("$path must exist", file.isFile)
            path to file.readText()
        }
    }

    @Test
    fun sampleAndTemplateStringsAreRenderable() {
        val hits = GuardRules.detectUnsupportedGlyphs(texts())
        assertTrue(
            "Unsupported glyphs:\n" +
                hits.joinToString("\n") { "${it.file}: ${it.reason}" },
            hits.isEmpty(),
        )
    }

    @Test
    fun coveredRangesMatchTheFontGenerationOptions() {
        // lv_font_montserrat_*.c was generated with --range 0x20-0x7F,0xB0,0x2022.
        assertTrue(0x20 in GuardRules.FONT_COVERED_RANGES.first())
        assertTrue(0x7E in GuardRules.FONT_COVERED_RANGES.first())
        assertTrue(0xB0 in GuardRules.FONT_COVERED_RANGES[1])
        assertTrue(0x2022 in GuardRules.FONT_COVERED_RANGES[2])
    }
}
