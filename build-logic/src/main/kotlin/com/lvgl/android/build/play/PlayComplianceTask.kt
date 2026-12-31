// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.

package com.lvgl.android.build.play

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * What a consumer app declares about its Play surface.
 *
 * Every field has a sane default, so an app with no runtime permissions and no
 * special files runs the same gate the framework applies to itself.
 *
 * @breadcrumb BC-051
 */
open class PlayComplianceExtension(objects: ObjectFactory) {

    /** Directory holding this module's sources and gradle files. Defaults to the project directory. */
    val rootDir: DirectoryProperty = objects.directoryProperty()

    /** Runtime permissions the manifest may request. Anything else fails. */
    val allowedPermissions: ListProperty<String> = objects.listProperty(String::class.java)

    /** Whether the manifest must declare the launcher `<queries>` block. */
    val requireLauncherQueries: Property<Boolean> = objects.property(Boolean::class.java)

    /** Activity that must declare MAIN/LAUNCHER. */
    val launcherActivity: Property<String> = objects.property(String::class.java)

    /** Non-exported activity the manifest must declare, e.g. `app/src/main/java/.../LicensesActivity.kt`. */
    val requiredActivityFile: Property<String> = objects.property(String::class.java)

    /** Extra files that must exist and be non-empty, relative to [rootDir]. */
    val requiredFiles: ListProperty<String> = objects.listProperty(String::class.java)

    init {
        requireLauncherQueries.convention(true)
        launcherActivity.convention("MainActivity")
        requiredActivityFile.convention("")
    }

    internal fun toModule(): PlayModule = PlayModule(
        prefix = "",
        allowedPermissions = allowedPermissions.get().toSet(),
        requireLauncherQueries = requireLauncherQueries.get(),
        launcherActivity = launcherActivity.get(),
        requiredActivityFile = requiredActivityFile.get(),
        requiredFiles = requiredFiles.get(),
    )
}

/**
 * Runs [PlayRules] against the module and fails the build on a violation.
 *
 * The detector reads every file it needs through [repoFiles], which here is a
 * reader over the module directory, so a missing file is reported as missing
 * instead of being treated as empty-and-acceptable.
 *
 * @breadcrumb BC-051
 */
abstract class PlayComplianceTask : DefaultTask() {

    @get:Internal
    abstract val rootDir: DirectoryProperty

    @get:Input
    abstract val allowedPermissions: ListProperty<String>

    @get:Input
    abstract val requireLauncherQueries: Property<Boolean>

    @get:Input
    abstract val launcherActivity: Property<String>

    @get:Input
    abstract val requiredActivityFile: Property<String>

    @get:Input
    abstract val requiredFiles: ListProperty<String>

    @TaskAction
    fun check() {
        val root = rootDir.get().asFile
        val module = PlayModule(
            prefix = "",
            allowedPermissions = allowedPermissions.get().toSet(),
            requireLauncherQueries = requireLauncherQueries.get(),
            launcherActivity = launcherActivity.get(),
            requiredActivityFile = requiredActivityFile.get(),
            requiredFiles = requiredFiles.get(),
        )
        val manifest = File(root, "app/src/main/AndroidManifest.xml")
        if (!manifest.isFile) {
            throw GradleException(
                "playCompliance: ${manifest.relativeTo(root)} is missing; the task cannot judge the app",
            )
        }
        val buildFile = File(root, "app/build.gradle.kts")
        if (!buildFile.isFile) {
            throw GradleException(
                "playCompliance: ${buildFile.relativeTo(root)} is missing; the task cannot judge the app",
            )
        }
        val strings = File(root, "app/src/main/res/values/strings.xml")
        val repoFiles = object : Map<String, String> by emptyMap<String, String>() {
            override fun get(key: String): String? {
                val file = File(root, key)
                return if (file.isFile) file.readText() else null
            }

            override fun containsKey(key: String): Boolean = File(root, key).isFile
        }
        val violations = PlayRules.detectViolations(
            module = module,
            appBuildText = buildFile.readText(),
            manifestText = manifest.readText(),
            stringsText = if (strings.isFile) strings.readText() else "",
            repoFiles = repoFiles,
        )
        if (violations.isNotEmpty()) {
            throw GradleException(
                "playCompliance: ${violations.size} violation(s)\n" +
                    violations.joinToString("\n") { "  ${it.file}: ${it.reason}" },
            )
        }
        logger.lifecycle("playCompliance: {} is Play-ready", root.name)
    }
}

/** Registers the `playCompliance` task and its `playCompliance` extension. */
internal fun org.gradle.api.Project.registerPlayCompliance(extension: PlayComplianceExtension) {
    extension.rootDir.convention(layout.projectDirectory)
    tasks.register("playCompliance", PlayComplianceTask::class.java) {
        group = "verification"
        description = "Checks the module against the framework's Google Play compliance rules"
        rootDir.set(extension.rootDir)
        allowedPermissions.set(extension.allowedPermissions)
        requireLauncherQueries.set(extension.requireLauncherQueries)
        launcherActivity.set(extension.launcherActivity)
        requiredActivityFile.set(extension.requiredActivityFile)
        requiredFiles.set(extension.requiredFiles)
    }
}
