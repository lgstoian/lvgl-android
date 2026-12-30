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
 * App screen ids are a process-wide registry, so two screens cannot share one.
 *
 * @breadcrumb BC-047
 * @guard-rule rule=app-screen-ids test=AppScreenIdGuardTest
 */
class AppScreenIdGuardTest {

    private val repoRoot: File = TestRepo.root

    private fun appSources(): List<Pair<String, String>> {
        val root = File(repoRoot, "app/src/main/java")
        assertTrue("app sources must exist at $root", root.isDirectory)
        val files = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()
        assertTrue("no Kotlin sources found under $root", files.isNotEmpty())
        return files.map { it.relativeTo(repoRoot).path.replace('\\', '/') to it.readText() }
    }

    @Test
    fun appScreenIdsAreUnique() {
        val hits = GuardRules.detectDuplicateAppScreenIds(appSources())
        assertTrue(
            "Duplicate app screen ids:\n" + hits.joinToString("\n") {
                "${'$'}{it.file}: ${'$'}{it.reason}"
            },
            hits.isEmpty(),
        )
    }
}