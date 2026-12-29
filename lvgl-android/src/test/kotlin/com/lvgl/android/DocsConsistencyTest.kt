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

    /**
     * The LVGL submodule is the single source of truth for the LVGL version.
     * Every document that states the shipped version must agree with it, or a
     * submodule bump silently leaves the docs (and the licence disclosure) on
     * the previous release — the same drift this test already guards for the
     * framework version.
     */
    @Test
    fun lvglVersionInDocsMatchesTheSubmodule() {
        val versionFile = File(repoRoot, "lvgl/include/lvgl/lv_version.h")
        assertTrue(
            "LVGL submodule is not checked out (missing ${versionFile.path}); " +
                "run 'git submodule update --init --recursive'",
            versionFile.isFile,
        )
        val header = versionFile.readText()
        fun field(name: String): Int {
            val match = Regex("""(?m)^#define\s+LVGL_VERSION_$name\s+(\d+)\s*$""").find(header)
            assertNotNull("lv_version.h must define LVGL_VERSION_$name", match)
            return match!!.groupValues[1].toInt()
        }
        val lvglVersion = "${field("MAJOR")}.${field("MINOR")}.${field("PATCH")}"

        /* The badge and the prose both state the version. */
        val readme = File(repoRoot, "README.md").readText()
        assertTrue(
            "README.md must state LVGL v$lvglVersion (badge and prose)",
            readme.contains("LVGL v$lvglVersion"),
        )
        val agents = File(repoRoot, "AGENTS.md").readText()
        assertTrue(
            "AGENTS.md must state LVGL v$lvglVersion",
            agents.contains("LVGL v$lvglVersion"),
        )
        val notices = File(repoRoot, "THIRD_PARTY_NOTICES.md").readText()
        assertTrue(
            "THIRD_PARTY_NOTICES.md must state the LVGL version v$lvglVersion",
            notices.contains("Version**: v$lvglVersion"),
        )
        val strings = File(repoRoot, "app/src/main/res/values/strings.xml").readText()
        assertTrue(
            "The in-app licence disclosure must state LVGL $lvglVersion",
            strings.contains("LVGL $lvglVersion\\n"),
        )
    }
}
