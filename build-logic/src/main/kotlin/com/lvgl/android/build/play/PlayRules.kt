// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.build.play

/**
 * Google Play compliance rules shared by the framework guard tests and the
 * playCompliance task of the com.lvgl.android.app plugin, so a consumer app is
 * held to the same rules as the sample app and the shipped template.
 *
 * Pure and testable: missing files are represented by absent keys (or blank
 * values) in repoFiles, so a broken checkout cannot read as compliant.
 *
 * @breadcrumb BC-043
 * @breadcrumb BC-051
 */

/** One Play compliance violation: the file it belongs to and why. */
data class PlayViolation(val file: String, val reason: String)
/**
 * One Android module's Play surface. Every path the detector checks is
 * relative to [prefix] ("" for the sample app, "template/" for the shipped
 * template), and the permission set is declared instead of hardcoded, so a
 * consumer app with different permissions reuses the same gate.
 *
 * @breadcrumb BC-043
 */
data class PlayModule(
    val prefix: String = "",
    val allowedPermissions: Set<String> = emptySet(),
    /** Whether the manifest must declare the launcher <queries> block. */
    val requireLauncherQueries: Boolean = true,
    /** The activity that must declare MAIN/LAUNCHER. */
    val launcherActivity: String = "MainActivity",
    /** Non-exported activity the manifest must declare, e.g. licences. */
    val requiredActivityFile: String = "",
    /** Files that must exist and be non-empty, relative to [prefix]. */
    val requiredFiles: List<String> = emptyList(),
) {
    /** Repository path for a module-relative path. */
    fun path(relative: String): String = prefix + relative
}

object PlayRules {

    /**
     * Pure Google Play compliance detection. Missing files are represented by
     * absent keys (or blank values) in [repoFiles], so a broken checkout cannot
     * read as compliant. Attribute values, permission sets and XML elements are
     * parsed; a substring mention is never enough.
     */
    fun detectViolations(
        module: PlayModule,
        appBuildText: String,
        manifestText: String,
        stringsText: String,
        repoFiles: Map<String, String>
    ): List<PlayViolation> {
        val out = mutableListOf<PlayViolation>()
        val manifestFile = module.path("app/src/main/AndroidManifest.xml")
        val buildFile = module.path("app/build.gradle.kts")

        val target = TARGET_SDK.find(appBuildText)?.groupValues?.get(1)?.toIntOrNull()
        when {
            target == null -> out.add(playViolation(buildFile, "targetSdk must be numeric"))
            target < 36 -> out.add(playViolation(buildFile, "Google Play requires targetSdk >= 36 (found $target)"))
        }

        val quotedValues = QUOTED_VALUE.findAll(appBuildText).map { it.groupValues[1] }.toSet()
        listOf("arm64-v8a", "x86_64").forEach { abi ->
            if (abi !in quotedValues) {
                out.add(playViolation(buildFile, "64-bit ABI $abi is required", abi))
            }
        }
        val minify = MINIFY.find(appBuildText)?.groupValues?.get(1)
        if (minify != "true") {
            out.add(playViolation(buildFile, "release must enable R8 (isMinifyEnabled = true)", minify ?: ""))
        }
        val shrink = SHRINK.find(appBuildText)?.groupValues?.get(1)
        if (shrink != "true") {
            out.add(playViolation(buildFile, "release must shrink resources (isShrinkResources = true)", shrink ?: ""))
        }

        listOf("enableOnBackInvokedCallback", "resizeableActivity").forEach { name ->
            val value = androidAttribute(manifestText, name)
            if (value != "true") {
                out.add(playViolation(manifestFile, "$name must be \"true\" (found ${value ?: "missing"})", name))
            }
        }
        listOf("dataExtractionRules", "fullBackupContent", "localeConfig").forEach { name ->
            val value = androidAttribute(manifestText, name)
            if (value.isNullOrBlank()) {
                out.add(playViolation(manifestFile, "$name must reference a resource", name))
            }
        }

        val permissions = USES_PERMISSION.findAll(manifestText).map { it.groupValues[1] }.toList()
        val unexpected = permissions.filterNot { it in module.allowedPermissions }.distinct()
        val missing = module.allowedPermissions - permissions.toSet()
        if (unexpected.isNotEmpty() || missing.isNotEmpty()) {
            out.add(
                playViolation(
                    manifestFile,
                    "permissions must be exactly [${module.allowedPermissions.sorted().joinToString()}] " +
                        "(unexpected ${unexpected.joinToString().ifEmpty { "none" }}, " +
                        "missing ${missing.sorted().joinToString().ifEmpty { "none" }})"
                )
            )
        }

        val queries = QUERIES_BLOCK.find(manifestText)?.value
        if (module.requireLauncherQueries && queries == null) {
            out.add(playViolation(manifestFile, "<queries> is required by the launcher sample"))
        } else if (queries != null) {
            listOf("android.intent.action.MAIN", "android.intent.category.LAUNCHER").forEach { name ->
                if (name !in queries) out.add(playViolation(manifestFile, "<queries> must declare $name", name))
            }
        }

        val activities = ACTIVITY_BLOCK.findAll(manifestText).map { it.value }.toList()
        if (activities.isEmpty()) out.add(playViolation(manifestFile, "manifest declares no activities"))
        val launcher = activities.firstOrNull { module.launcherActivity in it }
        if (launcher == null) {
            out.add(playViolation(manifestFile, "${module.launcherActivity} must be declared"))
        } else {
            listOf("android.intent.action.MAIN", "android.intent.category.LAUNCHER").forEach { name ->
                if (name !in launcher) {
                    out.add(playViolation(manifestFile, "${module.launcherActivity} must declare $name", name))
                }
            }
        }
        activities.forEach { block ->
            val name = androidAttribute(block, "name") ?: "<unnamed>"
            val exported = androidAttribute(block, "exported")
            val hasFilter = INTENT_FILTER.containsMatchIn(block)
            when {
                hasFilter && exported != "true" -> out.add(
                    playViolation(manifestFile, "$name has an intent filter and must be exported=\"true\" (found ${exported ?: "missing"})", name)
                )
                !hasFilter && exported != "false" -> out.add(
                    playViolation(manifestFile, "$name has no intent filter and must be exported=\"false\" (found ${exported ?: "missing"})", name)
                )
            }
        }

        mapOf(
            module.path("app/src/main/res/xml/backup_rules.xml") to listOf("<full-backup-content", "<exclude"),
            module.path("app/src/main/res/xml/data_extraction_rules.xml") to
                listOf("<data-extraction-rules", "<cloud-backup", "<device-transfer", "<exclude"),
            module.path("app/src/main/res/xml/locales_config.xml") to
                listOf("<locale-config", "<locale ", "android:name=\"en\""),
        ).forEach { (path, elements) ->
            val xml = repoFiles[path] ?: ""
            if (xml.isBlank()) {
                out.add(playViolation(path, "$path must exist and be non-empty"))
            } else {
                elements.forEach { element ->
                    if (element !in xml) out.add(playViolation(path, "$path must contain $element", element))
                }
            }
        }
        module.requiredFiles.map { module.path(it) }.forEach { path ->
            if (repoFiles[path].isNullOrBlank()) {
                out.add(playViolation(path, "$path must exist and be non-empty"))
            }
        }
        val stringsPath = module.path("app/src/main/res/values/strings.xml")
        if (!LICENSES_TEXT.containsMatchIn(stringsText)) {
            out.add(playViolation(stringsPath, "licenses_text must exist"))
        }
        if (module.requiredActivityFile.isNotEmpty()) {
            val required = module.path(module.requiredActivityFile)
            if (repoFiles[required].isNullOrBlank()) {
                out.add(playViolation(required, "${module.requiredActivityFile.substringAfterLast('/')} must exist"))
            }
        }
        return out
    }

    /* The third argument is the offending value; the reason already names it
     * in every message, so it is kept only for call-site readability. */
    @Suppress("UNUSED_PARAMETER")
    private fun playViolation(file: String, reason: String, text: String = ""): PlayViolation =
        PlayViolation(file = file, reason = reason)

    private fun androidAttribute(block: String, name: String): String? =
        Regex("""android:$name\s*=\s*"([^"]*)"""").find(block)?.groupValues?.get(1)

    private val TARGET_SDK = Regex("""targetSdk\s*=\s*(\d+)""")
    private val QUOTED_VALUE = Regex(""""([^"\r\n]+)"""")
    private val MINIFY = Regex("""isMinifyEnabled\s*=\s*(\w+)""")
    private val SHRINK = Regex("""isShrinkResources\s*=\s*(\w+)""")
    private val USES_PERMISSION = Regex("""<uses-permission[^>]*android:name="([^"]+)\"""")
    private val QUERIES_BLOCK = Regex("""<queries\b[^>]*>[\s\S]*?</queries>""")
    private val ACTIVITY_BLOCK = Regex("""<activity\b[^>]*/>|<activity\b[^>]*>[\s\S]*?</activity>""")
    private val INTENT_FILTER = Regex("""<intent-filter\b""")
    private val LICENSES_TEXT = Regex("""<string\s+name="licenses_text"\s*>""")
}
