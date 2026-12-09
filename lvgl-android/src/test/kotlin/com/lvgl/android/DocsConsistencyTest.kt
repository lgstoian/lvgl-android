// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fails when the governance documents disagree with the single version source.
 *
 * Documentation drift is silent otherwise: v1.3.0 shipped while SECURITY.md
 * and SUPPORT.md still said v1.2.0.
 */
class DocsConsistencyTest {

    private val repoRoot = TestRepo.root

    private fun currentVersion(): String {
        val props = File(repoRoot, "gradle.properties").readText()
        val version = Regex("""(?m)^lvgl\.versionName=(.+)$""")
            .find(props)?.groupValues?.get(1)?.trim()
        assertNotNull("gradle.properties must define lvgl.versionName", version)
        return version!!
    }

    @Test
    fun securityAndSupportApplyToTheCurrentVersion() {
        val version = currentVersion()
        listOf("SECURITY.md", "SUPPORT.md").forEach { doc ->
            val text = File(repoRoot, doc).readText()
            assertTrue(
                "$doc must say 'Applies to v$version' (currently $version)",
                text.contains("Applies to v$version"),
            )
        }
    }

    @Test
    fun changelogHasASectionForTheCurrentVersion() {
        val version = currentVersion()
        val changelog = File(repoRoot, "CHANGELOG.md").readText()
        assertTrue(
            "CHANGELOG.md must have a '## [$version]' section before a release",
            changelog.contains("## [$version]"),
        )
    }
}
