// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.build.play

import com.lvgl.android.build.LvglAppPlugin

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The consumer-side Play gate: it must pass a compliant module and fail a
 * broken one instead of reading a missing input as clean (fail closed).
 *
 * @breadcrumb BC-051
 */
class PlayComplianceTaskTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun module(
        manifest: String = MANIFEST,
        build: String = BUILD,
        strings: String = STRINGS,
        permissions: List<String> = emptyList(),
        extraFiles: Map<String, String> = DEFAULT_FILES,
    ): Project {
        val root = folder.newFolder("module")
        write(root, "app/src/main/AndroidManifest.xml", manifest)
        write(root, "app/build.gradle.kts", build)
        write(root, "app/src/main/res/values/strings.xml", strings)
        extraFiles.forEach { (path, text) -> write(root, path, text) }

        val project = ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply(LvglAppPlugin::class.java)
        val extension = project.extensions.getByType(PlayComplianceExtension::class.java)
        extension.allowedPermissions.set(permissions)
        extension.requiredFiles.set(listOf("PRIVACY.md"))
        extension.requiredActivityFile.set("app/src/main/java/com/example/LicensesActivity.kt")
        extension.rootDir.set(root)
        return project
    }

    private fun write(root: File, path: String, text: String) {
        val file = File(root, path)
        file.parentFile.mkdirs()
        file.writeText(text)
    }

    private fun run(project: Project) {
        val task = project.tasks.getByName("playCompliance") as PlayComplianceTask
        task.check()
    }

    @Test
    fun compliantModulePasses() {
        run(module())
    }

    @Test
    fun undeclaredPermissionFails() {
        val error = runCatching { run(module(permissions = listOf("android.permission.CAMERA"))) }
            .exceptionOrNull()
        assertTrue("an undeclared permission must fail", error is GradleException)
        assertTrue("the message names the permission", "CAMERA" in error!!.message!!)
    }

    @Test
    fun missingRequiredFileFails() {
        val error = runCatching { run(module(extraFiles = DEFAULT_FILES - "PRIVACY.md")) }
            .exceptionOrNull()
        assertTrue("a missing required file must fail", error is GradleException)
        assertTrue("the message names the file", "PRIVACY.md" in error!!.message!!)
    }

    @Test
    fun missingManifestIsReportedInsteadOfPassing() {
        val root = folder.newFolder("no-manifest")
        write(root, "app/build.gradle.kts", BUILD)
        val project = ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply(LvglAppPlugin::class.java)
        val error = runCatching { run(project) }.exceptionOrNull()
        assertTrue("a module without a manifest must fail", error is GradleException)
        assertTrue("the message names the manifest", "AndroidManifest.xml" in error!!.message!!)
    }

    private companion object {
        const val MANIFEST = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
              <queries>
                <intent>
                  <action android:name="android.intent.action.MAIN" />
                  <category android:name="android.intent.category.LAUNCHER" />
                </intent>
              </queries>
              <application
                  android:dataExtractionRules="@xml/data_extraction_rules"
                  android:fullBackupContent="@xml/backup_rules"
                  android:enableOnBackInvokedCallback="true"
                  android:localeConfig="@xml/locales_config"
                  android:resizeableActivity="true">
                <activity android:name=".MainActivity" android:exported="true">
                  <intent-filter>
                    <action android:name="android.intent.action.MAIN" />
                    <category android:name="android.intent.category.LAUNCHER" />
                  </intent-filter>
                </activity>
              </application>
            </manifest>
        """

        const val BUILD = """
            android {
              defaultConfig {
                targetSdk = 36
                ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
              }
              buildTypes { release {
                isMinifyEnabled = true
                isShrinkResources = true
              } }
            }
        """

        const val STRINGS = """<resources><string name="licenses_text">Licences</string></resources>"""

        val DEFAULT_FILES = mapOf(
            "app/src/main/res/xml/backup_rules.xml" to
                "<full-backup-content><exclude domain=\"root\" path=\".\" /></full-backup-content>",
            "app/src/main/res/xml/data_extraction_rules.xml" to
                "<data-extraction-rules><cloud-backup><exclude domain=\"root\" path=\".\" />" +
                    "</cloud-backup><device-transfer><exclude domain=\"root\" path=\".\" />" +
                    "</device-transfer></data-extraction-rules>",
            "app/src/main/res/xml/locales_config.xml" to
                "<locale-config><locale android:name=\"en\" /></locale-config>",
            "app/src/main/java/com/example/LicensesActivity.kt" to "class LicensesActivity",
            "PRIVACY.md" to "# Privacy",
        )
    }
}
