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
 * The shipped template is checked by the same Play gate as the sample app, with
 * the template's own prefix and an empty permission set. A template that a new
 * app inherits must not hand that app a Play rejection.
 *
 * @breadcrumb BC-043
 * @guard-rule rule=play-compliance-template test=TemplatePlayComplianceGuardTest
 */
class TemplatePlayComplianceGuardTest {

    private val repoRoot: File = TestRepo.root

    private val template = PlayModule(
        prefix = "template/",
        allowedPermissions = emptySet(),
        requireLauncherQueries = false,
        requiredActivityFile = "app/src/main/java/com/example/lvglapp/LicensesActivity.kt",
        requiredFiles = listOf("PRIVACY.md"),
    )

    private fun violations(): List<PlayViolation> {
        val paths = listOf(
            "app/build.gradle.kts",
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/values/strings.xml",
            "app/src/main/res/xml/backup_rules.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/locales_config.xml",
            template.requiredActivityFile,
        ) + template.requiredFiles
        val repoFiles = paths.associate { relative ->
            val path = template.path(relative)
            val file = File(repoRoot, path)
            assertTrue("$path must exist", file.isFile)
            path to file.readText()
        }
        return PlayRules.detectViolations(
            module = template,
            appBuildText = repoFiles.getValue(template.path("app/build.gradle.kts")),
            manifestText = repoFiles.getValue(template.path("app/src/main/AndroidManifest.xml")),
            stringsText = repoFiles.getValue(template.path("app/src/main/res/values/strings.xml")),
            repoFiles = repoFiles,
        )
    }

    private fun assertNoViolationMatching(part: String) {
        val hits = violations().filter { part in it.reason || part in it.file }
        assertTrue(
            "Play compliance violation '$part':\n" + hits.joinToString("\n") { "${it.file}: ${it.reason}" },
            hits.isEmpty(),
        )
    }

    @Test
    fun templatePassesThePlayGate() {
        val hits = violations()
        assertTrue(
            "Template Play compliance violations:\n" +
                hits.joinToString("\n") { "${it.file}: ${it.reason}" },
            hits.isEmpty(),
        )
    }

    @Test
    fun templateTargetsTheCurrentApiLevel() {
        assertNoViolationMatching("targetSdk")
    }

    @Test
    fun templateShips64BitAbis() {
        assertNoViolationMatching("64-bit ABI")
    }

    @Test
    fun templateReleaseIsMinifiedAndShrunk() {
        assertNoViolationMatching("isMinifyEnabled")
        assertNoViolationMatching("isShrinkResources")
    }

    @Test
    fun templateShipsNoPermissions() {
        assertNoViolationMatching("permissions must be exactly")
    }

    @Test
    fun templateDeclaresPlayAttributes() {
        listOf(
            "dataExtractionRules", "fullBackupContent", "enableOnBackInvokedCallback",
            "resizeableActivity", "localeConfig",
        ).forEach { assertNoViolationMatching(it) }
    }

    @Test
    fun templateShipsBackupAndLocaleRules() {
        assertNoViolationMatching("backup_rules.xml")
        assertNoViolationMatching("data_extraction_rules.xml")
        assertNoViolationMatching("locales_config.xml")
    }

    @Test
    fun templateDisclosesLicences() {
        assertNoViolationMatching("licenses_text")
        assertNoViolationMatching("LicensesActivity")
    }

    @Test
    fun templateShipsAPrivacyPolicy() {
        assertNoViolationMatching("PRIVACY.md")
    }

    @Test
    fun templateMainActivityIsLaunchable() {
        assertNoViolationMatching("MainActivity")
        assertNoViolationMatching("no activities")
    }
}
