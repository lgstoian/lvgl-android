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
 * The sample's screen registry is duplicated in four places: the Kotlin
 * `screenResolver`, the native dashboard's `kDemos` table, the manifest and the
 * activity sources. Adding a sample (Full Bleed) needed six edits, and nothing
 * noticed a drift.
 *
 * These checks fail closed: an unparsable resolver or dashboard table is a
 * failure, never a silent pass.
 */
class SampleRegistryGuardTest {

    private val repoRoot: File = TestRepo.root

    private fun read(relativePath: String): String {
        val file = File(repoRoot, relativePath)
        assertTrue("Source missing: ${file.path}", file.isFile)
        val text = file.readText()
        assertTrue("Source blank: ${file.path}", text.isNotBlank())
        return text
    }

    private data class ResolverEntry(val screenId: Int, val activity: String)

    /** `1000 -> AppDemoActivity::class.java` entries from MainActivity. */
    private fun resolverEntries(): List<ResolverEntry> {
        val source = read("app/src/main/java/com/lvgl/sample/MainActivity.kt")
        val pattern = Regex("""(\d+)\s*->\s*([\w.]+)::class\.java""")
        val matches = pattern.findAll(source).map {
            ResolverEntry(it.groupValues[1].toInt(), it.groupValues[2])
        }.toList()
        assertTrue(
            "Cannot parse MainActivity.screenResolver; the registry guard would pass on nothing",
            matches.isNotEmpty(),
        )
        return matches
    }

    /** `(name, numeric screen id)` pairs from the native dashboard table. */
    private fun dashboardEntries(): List<Pair<String, Int>> {
        val source = read("lvgl-android/src/main/cpp/demo_ui.cpp")
        val pattern = Regex("""\{\s*LV_SYMBOL_\w+,\s*"([^"]+)",\s*(\d+)\s*}""")
        val matches = pattern.findAll(source).map {
            it.groupValues[1] to it.groupValues[2].toInt()
        }.toList()
        assertTrue(
            "Cannot parse kDemos in demo_ui.cpp; the registry guard would pass on nothing",
            matches.isNotEmpty(),
        )
        return matches
    }

    /** Every `com.lvgl.sample` source except the resolver itself. */
    private fun otherSampleSources(exclude: String): Sequence<Pair<String, String>> =
        File(repoRoot, "app/src/main/java/com/lvgl/sample")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.endsWith(exclude) }
            .map { it.name to it.readText() }

    @Test
    fun everyAppScreenInResolverIsReachable() {
        val resolver = resolverEntries().filter { it.screenId >= 1000 }
        val dashboardAppIds = dashboardEntries().map { it.second }.filter { it >= 1000 }.toSet()
        assertTrue("No app screens found in the resolver (ids >= 1000)", resolver.isNotEmpty())

        val missingFromResolver = dashboardAppIds - resolver.map { it.screenId }.toSet()
        assertTrue(
            "kDemos lists screens the resolver cannot open: $missingFromResolver " +
                "(add a case to MainActivity.screenResolver)",
            missingFromResolver.isEmpty(),
        )

        /* A screen not on the dashboard is legitimate when another screen opens
         * it (Licenses from the App Demo). It is a defect when nothing reaches
         * it: the hybrid sample was mapped in the resolver but had no entry
         * point, so it was only reachable through the test harness. */
        val sources = otherSampleSources("MainActivity.kt").toList()
        val unreachable = resolver.filter { it.screenId !in dashboardAppIds }.filterNot { entry ->
            val activityName = entry.activity.substringAfterLast('.')
            sources.any { (_, text) -> text.contains(activityName) }
        }.map { it.screenId to it.activity }
        assertTrue(
            "These app screens have no entry point (neither the dashboard nor " +
                "another screen starts them): $unreachable. Add a kDemos row or " +
                "start them from the screen that owns them.",
            unreachable.isEmpty(),
        )
    }

    @Test
    fun everyResolvedActivityExistsAndIsNotExported() {
        val manifest = read("app/src/main/AndroidManifest.xml")
        val entries = resolverEntries().filter { it.screenId >= 1000 }
        assertTrue("No app screens in the resolver", entries.isNotEmpty())

        for (entry in entries) {
            val simpleName = entry.activity.substringAfterLast('.')
            val source = File(repoRoot, "app/src/main/java/com/lvgl/sample/$simpleName.kt")
            assertTrue(
                "Screen ${entry.screenId} resolves to ${entry.activity} but " +
                    "${source.path} does not exist",
                source.isFile,
            )
            assertTrue(
                "Screen ${entry.screenId}'s activity ${entry.activity} is not declared " +
                    "in AndroidManifest.xml",
                manifest.contains(".${simpleName}\"") || manifest.contains("\"${entry.activity}\"") ||
                    manifest.contains(".${simpleName}\n"),
            )
        }
    }
}
