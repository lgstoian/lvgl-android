// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.guards

import com.lvgl.android.TestRepo
import com.lvgl.android.build.play.PlayModule
import com.lvgl.android.build.play.PlayViolation
import com.lvgl.android.build.play.PlayRules

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Machine-checkable Google Play readiness rules.
 *
 * Every rule is detected by [PlayRules.detectViolations], the
 * same pure function the canary suite exercises with broken and clean fixtures.
 *
 * @breadcrumb BC-035
 * @breadcrumb BC-037
 * @breadcrumb BC-051
 * @guard-rule rule=play-compliance test=PlayComplianceGuardTest
 */
class PlayComplianceGuardTest {

    private val repoRoot: File = locateRepoRoot()
    private val appBuild: File = File(repoRoot, "app/build.gradle.kts")
    private val manifest: File = File(repoRoot, "app/src/main/AndroidManifest.xml")
    private val strings: File = File(repoRoot, "app/src/main/res/values/strings.xml")

    private fun locateRepoRoot(): File = TestRepo.root

    /** The sample app's Play surface; the template's is checked separately. */
    private val sample = PlayModule(
        allowedPermissions = setOf("android.permission.CAMERA"),
        requiredActivityFile = "app/src/main/java/com/lvgl/sample/LicensesActivity.kt",
        requiredFiles = listOf("PRIVACY.md", "docs/play-store.md"),
    )

    private fun violations(): List<PlayViolation> {
        assertTrue("app/build.gradle.kts must exist", appBuild.isFile)
        assertTrue("AndroidManifest.xml must exist", manifest.isFile)
        assertTrue("strings.xml must exist", strings.isFile)
        val paths = sample.requiredFiles + listOf(
            "app/src/main/res/xml/backup_rules.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/locales_config.xml",
            sample.requiredActivityFile,
        )
        val repoFiles = paths.associateWith { path ->
            val file = File(repoRoot, path)
            if (file.isFile) file.readText() else ""
        }
        return PlayRules.detectViolations(
            module = sample,
            appBuildText = appBuild.readText(),
            manifestText = manifest.readText(),
            stringsText = strings.readText(),
            repoFiles = repoFiles,
        )
    }

    private fun assertNoViolationMatching(part: String) {
        val hits = violations().filter { part in it.reason }
        assertTrue(
            "Play compliance violation '$part':\n" + hits.joinToString("\n") { it.reason },
            hits.isEmpty(),
        )
    }

    @Test
    fun playComplianceDetectorPassesTheRepo() {
        val hits = violations()
        assertTrue(
            "Play compliance violations:\n" + hits.joinToString("\n") { "${it.file}: ${it.reason}" },
            hits.isEmpty(),
        )
    }

    @Test
    fun targetsCurrentApiLevel() {
        assertNoViolationMatching("targetSdk")
    }

    @Test
    fun ships64BitAbis() {
        assertNoViolationMatching("64-bit ABI")
    }

    @Test
    fun releaseBuildIsOptimised() {
        assertNoViolationMatching("isMinifyEnabled")
        assertNoViolationMatching("isShrinkResources")
    }

    @Test
    fun manifestDeclaresPlayAttributes() {
        listOf(
            "dataExtractionRules", "fullBackupContent", "enableOnBackInvokedCallback",
            "resizeableActivity", "localeConfig",
        ).forEach { assertNoViolationMatching(it) }
    }

    @Test
    fun declaresOnlyTheRequiredPermissions() {
        assertNoViolationMatching("permission.CAMERA")
    }

    @Test
    fun declaresQueriesForPackageVisibility() {
        assertNoViolationMatching("<queries>")
    }

    @Test
    fun mainActivityIsLaunchable() {
        assertNoViolationMatching("MainActivity")
        assertNoViolationMatching("no activities")
    }

    @Test
    fun activityExportedFlagsMatchIntentFilters() {
        assertNoViolationMatching("must be exported")
    }

    @Test
    fun backupAndLocaleResourcesExist() {
        assertNoViolationMatching("app/src/main/res/xml/")
    }

    @Test
    fun privacyPolicyAndPlayChecklistExist() {
        assertNoViolationMatching("PRIVACY.md")
        assertNoViolationMatching("docs/play-store.md")
    }

    @Test
    fun disclosesOpenSourceLicenses() {
        assertNoViolationMatching("licenses_text")
        assertNoViolationMatching("LicensesActivity")
    }
}
