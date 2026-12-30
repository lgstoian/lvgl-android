// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.guards

import com.lvgl.android.annotations.SourceComments

/**
 * Pure detection logic for the source-level guard rules. Extracted from the
 * guard tests so the canary suite (GuardCanaryTest) can prove each detector
 * both catches a violation and ignores a clean fixture, and so the canaries
 * exercise the exact public functions the production tests call.
 *
 * @breadcrumb BC-014
 * @breadcrumb BC-031
 * @breadcrumb BC-035
 * @breadcrumb BC-036
 * @breadcrumb BC-037
 * @guard-rule rule=no-set-content-view test=HardRuleGuardTest
 * @guard-rule rule=all-app-types test=HardRuleGuardTest
 * @guard-rule rule=no-hardcoded-strings test=HardRuleGuardTest
 * @guard-rule rule=demo-ui-single-source test=HardRuleGuardTest
 * @guard-rule rule=dynamic-harness-crash-detection test=DynamicHarnessGuardTest
 * @guard-rule rule=play-compliance test=PlayComplianceGuardTest
 * @guard-rule rule=app-screen-ids test=AppScreenIdGuardTest
 * @guard-rule rule=play-compliance-template test=TemplatePlayComplianceGuardTest
 * @guard-rule rule=wired-motion-config test=V130GuardTest
 * @guard-rule rule=wired-native-motion-setter test=V130GuardTest
 * @guard-rule rule=wired-scroll-throw test=V130GuardTest
 * @guard-rule rule=camera-aspect-active-array test=V130GuardTest
 * @guard-rule rule=wired-camera-aspect-listener test=V130GuardTest
 */
object GuardRules {

    /** Registry of implemented guard rules; MachineCommentValidationTest asserts
     *  that every guard-rule annotation names one of these. */
    val RULE_NAMES: Set<String> = setOf(
        "no-set-content-view",
        "all-app-types",
        "no-hardcoded-strings",
        "demo-ui-single-source",
        "machine-comments",
        "guard-canary",
        "layout-lint",
        "play-compliance",
        "play-compliance-template",
        "app-screen-ids",
        "dynamic-harness-crash-detection",
        "release-workflow",
        "wired-multiwindow-pip",
        "wired-gesture-results",
        "wired-performance-caller",
        "wired-launcher-receiver",
        "wired-accessibility-announcements",
        "wired-camera-permission",
        "wired-ui-event-bridge",
        "wired-motion-config",
        "wired-native-motion-setter",
        "wired-scroll-throw",
        "camera-aspect-active-array",
        "wired-camera-aspect-listener",
        "jni-method-names-kept",
    )

    data class Violation(
        val file: String,
        val line: Int,
        val text: String,
        val reason: String
    )

    /**
     * Detect `setContentView(` calls in a LvglActivity subclass. Comments are
     * stripped first so a mention in a doc comment is not a false positive.
     * `LvglActivity` itself owns the surface and calls it once, so only files
     * that declare a subclass (directly or via another Lvgl*Activity) count.
     */
    fun detectSetContentView(fileName: String, content: String): List<Violation> {
        val stripped = SourceComments.stripComments(content)
        if (!LVGL_ACTIVITY_SUBCLASS.containsMatchIn(stripped)) return emptyList()
        val out = mutableListOf<Violation>()
        stripped.lines().forEachIndexed { idx, line ->
            if (SET_CONTENT_VIEW.containsMatchIn(line)) {
                out.add(
                    Violation(
                        file = fileName,
                        line = idx + 1,
                        text = line.trim(),
                        reason = "LvglActivity subclasses must NOT call setContentView()"
                    )
                )
            }
        }
        return out
    }

    /**
     * Detect user-visible string literals in an activity source. Log tags,
     * class refs, resource lookups and identifier-like keys are ignored.
     */
    fun detectHardcodedUserStrings(fileName: String, content: String): List<Violation> {
        val out = mutableListOf<Violation>()
        content.lines().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (IGNORED_LINE.containsMatchIn(line)) return@forEachIndexed
            STRING_LITERAL.findAll(line).forEach { m ->
                val text = m.groupValues[1]
                // Annotation arguments (@SuppressLint("MissingPermission")) are
                // framework keys, not prose. Exclude only the literal that is
                // inside the annotation, never the rest of the line: a
                // user-visible literal following the annotation must still fail.
                if (ANNOTATION_ARGUMENT.containsMatchIn(line.substring(0, m.range.first))) {
                    return@forEach
                }
                if (isUserVisible(text)) {
                    out.add(
                        Violation(
                            file = fileName,
                            line = idx + 1,
                            text = "\"$text\"",
                            reason = "user-visible string must come from strings.xml"
                        )
                    )
                }
            }
        }
        return out
    }

    /** True for literals that look like user-visible prose rather than keys. */
    fun isUserVisible(text: String): Boolean {
        if (text.length <= 3) return false
        if (!text[0].isLetter()) return false
        if (text.startsWith("LVGL") || text.startsWith("com.") || text.startsWith("android")) return false
        if (text.contains("R.string") || text.contains("::class") || text.contains(".java")) return false
        if (text.all { it.isUpperCase() || it == '_' || it.isDigit() }) return false
        return true
    }

    /** Apply every source-level hard rule to a set of named sources. Production
     *  tests and wiring canaries must call this same entry point. */
    fun detectHardRuleViolations(sources: List<Pair<String, String>>): List<Violation> =
        sources.flatMap { (name, content) ->
            detectSetContentView(name, content) + detectHardcodedUserStrings(name, content)
        }

    /**
     * App-screen ids are a process-wide registry (com.lvgl.android.ui.LvglUi):
     * two screens that declare the same id replace each other's tree, and a
     * back navigation from one unregisters the other. The sample shipped
     * exactly that bug (Drawing and Licenses both 1001, and the Hybrid
     * activity's second screen also 1001), so the ids are checked as a set.
     *
     * Only constants at or above 1000 (APP_SCREEN_BASE) are considered;
     * built-in screens below 1000 are not app screens.
     *
     * @breadcrumb BC-047
     */
    fun detectDuplicateAppScreenIds(sources: List<Pair<String, String>>): List<Violation> {
        val declared = mutableMapOf<Int, MutableList<String>>()
        sources.forEach { (name, content) ->
            APP_SCREEN_ID.findAll(SourceComments.stripComments(content)).forEach { match ->
                val id = match.groupValues[1].toIntOrNull() ?: return@forEach
                declared.getOrPut(id) { mutableListOf() }.add(name)
            }
        }
        return declared
            .filterValues { it.size > 1 }
            .flatMap { (id, files) ->
                files.sorted().map { file ->
                    Violation(
                        file = file,
                        line = 0,
                        text = "SCREEN_ID = $id",
                        reason = "app screen id $id is declared by more than one screen (" +
                            files.sorted().joinToString() + "); the registry is process-wide, so one screen replaces the other",
                    )
                }
            }
            .sortedBy { it.file }
    }

    /**
     * Detect duplicated screen builders: every builder declared in demo_ui.h
     * must be implemented in demo_ui.cpp or demo_showcase.cpp, and the port
     * must not create LVGL objects itself (no duplication hard rule, BC-016).
     */
    fun detectDuplicateScreenBuilders(
        header: String,
        impl: String,
        showcase: String,
        port: String
    ): List<Violation> {
        val out = mutableListOf<Violation>()
        val declared = BUILDER_DECL.findAll(header).map { it.groupValues[1] }.toSet()
        val defined = BUILDER_DEF.findAll(impl).map { it.groupValues[1] }.toSet()
        val definedShowcase = BUILDER_DEF.findAll(showcase).map { it.groupValues[1] }.toSet()
        declared.sorted().forEach { name ->
            if (name !in defined && name !in definedShowcase) {
                out.add(
                    Violation(
                        file = "demo_ui.h",
                        line = 0,
                        text = name,
                        reason = "declared but not implemented in demo_ui.cpp/demo_showcase.cpp"
                    )
                )
            }
        }
        PORT_UI.findAll(port).forEach { m ->
            out.add(
                Violation(
                    file = "lvgl_port.cpp",
                    line = 0,
                    text = m.value,
                    reason = "port must not build LVGL UI; use demo_ui.cpp/demo_showcase.cpp"
                )
            )
        }
        return out
    }

    /**
     * Extract the crash regex from the dynamic harness script, or null when the
     * script does not define `$crashPattern`.
     */
    fun dynamicHarnessCrashPattern(harness: String): String? =
        Regex("""\bcrashPattern\s*=\s*'([^']+)'""").find(harness)?.groupValues?.get(1)

    /**
     * Detect a crash pattern that is not scoped to the sample app.
     *
     * Broad markers ("FATAL", "start timeout", bare "SIGSEGV") also match
     * system-process noise on an unaccelerated CI emulator: the Bluetooth stack
     * logs "AdapterState: Start Timeout Delay: 4000" and then SIGABRTs in its own
     * process, which failed an otherwise healthy walk (BC-036).
     */
    fun detectUnscopedCrashPattern(harness: String): List<Violation> {
        val pattern = dynamicHarnessCrashPattern(harness)
            ?: return listOf(
                Violation(
                    file = "tools/dynamic-test.ps1",
                    line = 0,
                    text = "\$crashPattern",
                    reason = "harness must define the crash pattern"
                )
            )
        val broad = pattern.split('|').filter { alternative ->
            BROAD_CRASH_TOKENS.any { it in alternative } &&
                "com\\.lvgl\\.sample" !in alternative
        }
        if (broad.isEmpty()) return emptyList()
        return listOf(
            Violation(
                file = "tools/dynamic-test.ps1",
                line = 0,
                text = pattern,
                reason = "crash pattern must be scoped to com.lvgl.sample; " +
                    "broad markers match system-process noise: ${
                        broad.joinToString(", ")
                    }"
            )
        )
    }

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

    /**
     * Pure Google Play compliance detection. Missing files are represented by
     * absent keys (or blank values) in [repoFiles], so a broken checkout cannot
     * read as compliant. Attribute values, permission sets and XML elements are
     * parsed; a substring mention is never enough.
     */
    fun detectPlayComplianceViolations(
        module: PlayModule,
        appBuildText: String,
        manifestText: String,
        stringsText: String,
        repoFiles: Map<String, String>
    ): List<Violation> {
        val out = mutableListOf<Violation>()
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

    /**
     * Fail-closed check of the two release workflows. A workflow that silently
     * drops its emulator API level, its release smoke, its AAB bundling flag,
     * its lint gate or its size gate must fail the guard suite instead of
     * shipping an unverified release. The detection is purely textual: no
     * workflow file is read here, so the same code powers the canary fixtures
     * and the production test (BC-037).
     *
     * An explicitly named diagnostic `fallback` step may use an older API image
     * when no API 36 image is available; it never counts as target-level
     * coverage and must not mask the primary job's failure.
     */
    fun detectReleaseWorkflowGaps(ciText: String, releaseText: String): List<Violation> {
        val out = mutableListOf<Violation>()
        out.addAll(detectWorkflowApiLevel(ciText, CI_WORKFLOW))
        out.addAll(detectWorkflowApiLevel(releaseText, RELEASE_WORKFLOW))

        if (!SMOKE_ONLY_MARKER.containsMatchIn(releaseText)) {
            out.add(workflowViolation(RELEASE_WORKFLOW, "release smoke must run with SMOKE_ONLY=1"))
        }
        if (!CI_DYNAMIC_MARKER.containsMatchIn(releaseText)) {
            out.add(workflowViolation(RELEASE_WORKFLOW, "release smoke must invoke tools/ci-dynamic.sh"))
        }
        if (!releaseText.contains("-Plvgl.bundleNoSplits=true")) {
            out.add(workflowViolation(RELEASE_WORKFLOW, "AAB bundling must pass -Plvgl.bundleNoSplits=true"))
        }
        if (!ciText.contains("lintVitalRelease")) {
            out.add(workflowViolation(CI_WORKFLOW, "CI must run lintVitalRelease"))
        }
        if (!ciText.contains("size-report.ps1")) {
            out.add(workflowViolation(CI_WORKFLOW, "CI must run tools/size-report.ps1"))
        }
        out.addAll(detectContinueOnErrorOnSmoke(releaseText))
        return out
    }

    /** A primary emulator step must target API 36; only a clearly named
     *  diagnostic fallback step may mention an older image. */
    private fun detectWorkflowApiLevel(text: String, file: String): List<Violation> {
        val out = mutableListOf<Violation>()
        val lines = text.lines()
        val blocks = workflowStepBlocks(lines)
        val levels = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            API_LEVEL.findAll(line).forEach { levels.add(idx to it.groupValues[1]) }
        }
        if (levels.none { it.second == "36" }) {
            out.add(workflowViolation(file, "$file must configure api-level: 36 (found: " +
                levels.joinToString { it.second } + ")"))
        }
        levels.filter { it.second != "36" }.forEach { (idx, level) ->
            val block = blocks.firstOrNull { idx in it.startLine until it.endLine }
            val diagnostic = block?.text?.contains("fallback", ignoreCase = true) == true
            if (!diagnostic) {
                out.add(
                    Violation(
                        file = file,
                        line = idx + 1,
                        text = lines[idx].trim(),
                        reason = "primary emulator step must use api-level: 36 (found $level)"
                    )
                )
            }
        }
        return out
    }

    /** `continue-on-error` in or immediately around the release smoke step
     *  would let a crashing release publish, so it is always a violation. */
    private fun detectContinueOnErrorOnSmoke(text: String): List<Violation> {
        val lines = text.lines()
        val out = mutableListOf<Violation>()
        workflowStepBlocks(lines).forEach { block ->
            val inStep = lines.subList(block.startLine, block.endLine)
            val isSmoke = inStep.any {
                SMOKE_ONLY_MARKER.containsMatchIn(it) || CI_DYNAMIC_MARKER.containsMatchIn(it)
            }
            if (!isSmoke) return@forEach
            val from = maxOf(0, block.startLine - 8)
            val until = minOf(lines.size, block.endLine + 1)
            for (idx in from until until) {
                if (CONTINUE_ON_ERROR.containsMatchIn(lines[idx])) {
                    out.add(
                        Violation(
                            file = RELEASE_WORKFLOW,
                            line = idx + 1,
                            text = lines[idx].trim(),
                            reason = "the release smoke step must not set continue-on-error"
                        )
                    )
                }
            }
        }
        return out
    }

    private data class WorkflowStep(val startLine: Int, val endLine: Int, val text: String)

    /** Split a workflow into YAML step blocks, including each step's leading
     *  comment lines so a `fallback` marker written above `- name:` is visible. */
    private fun workflowStepBlocks(lines: List<String>): List<WorkflowStep> {
        val starts = mutableListOf<Int>()
        lines.forEachIndexed { idx, line ->
            if (STEP_START.containsMatchIn(line)) starts.add(idx)
        }
        return starts.mapIndexed { i, start ->
            val end = starts.getOrElse(i + 1) { lines.size }
            val header = generateSequence(start - 1) { it - 1 }
                .takeWhile { it >= 0 && lines[it].trimStart().startsWith("#") }
                .lastOrNull() ?: start
            WorkflowStep(header, end, lines.subList(header, end).joinToString("\n"))
        }
    }

    private fun workflowViolation(file: String, reason: String): Violation =
        Violation(file = file, line = 0, text = "", reason = reason)

    /** Fail-closed check for tools/size-report.ps1: the ABI presence assertion
     *  must exist in the script itself, not just in CI configuration. */
    fun detectMissingAbiPresenceCheck(script: String): List<Violation> {
        val out = mutableListOf<Violation>()
        val file = "tools/size-report.ps1"
        val quoted = QUOTED_VALUE.findAll(script).map { it.groupValues[1] }.toSet()
        listOf("arm64-v8a", "x86_64", "universal").forEach { abi ->
            if (abi !in quoted) {
                out.add(Violation(file, 0, abi, "size report must assert the $abi release APK exists"))
            }
        }
        if (!MISSING_ABI_FAILURE.containsMatchIn(script)) {
            out.add(Violation(file, 0, "Write-Error", "size report must fail clearly when an ABI APK is missing"))
        }
        return out
    }

    private fun playViolation(file: String, reason: String, text: String = ""): Violation =
        Violation(file = file, line = 0, text = text, reason = reason)

    private fun androidAttribute(block: String, name: String): String? =
        Regex("""android:$name\s*=\s*"([^"]*)"""").find(block)?.groupValues?.get(1)

    /**
     * Tokens that also match system-process noise. An alternative may use one
     * only when that same alternative is scoped to the sample app.
     */
    private val BROAD_CRASH_TOKENS = listOf("FATAL", "ANR", "SIGSEGV", "start timeout")

    /** Framework components that must never be removed (no feature removals). */
    val requiredFeatures: Map<String, String> = mapOf(
        "IME service" to "input/LvglInputMethodService.kt",
        "Launcher activity" to "launcher/LvglLauncherActivity.kt",
        "Game activity" to "game/LvglGameActivity.kt",
        "Camera preview" to "camera/LvglCameraPreview.kt",
        "Engine" to "engine/LvglEngine.kt",
        "Activity base" to "activity/LvglActivity.kt",
        "Surface view" to "view/LvglSurfaceView.kt",
        "Material theme" to "theme/MaterialTheme.kt",
        "Theme bridge" to "theme/LvglThemeBridge.kt",
        "DPI manager" to "config/DpiManager.kt",
        "Display metrics" to "config/DisplayMetricsManager.kt",
        "Configuration" to "config/ConfigurationManager.kt",
        "Multiwindow" to "window/MultiWindowManager.kt",
        "Navigation" to "navigation/LvglNavigation.kt",
        "Input processor" to "input/LvglInputProcessor.kt",
        "Gesture recognizer" to "input/LvglGestureRecognizer.kt",
        "Hardware keyboard" to "input/HardwareKeyboardHandler.kt",
        "Performance monitor" to "perf/LvglPerformanceMonitor.kt",
        "Accessibility manager" to "accessibility/LvglAccessibilityManager.kt",
        "Focus navigation" to "accessibility/LvglFocusNavigation.kt",
        "Screen reader" to "accessibility/LvglScreenReader.kt",
    )

    // ---- feature wiring guards ---------------------------------------------
    //
    // A file existing is not evidence that the feature works. These detectors
    // read the CALL SITES, not just the class declarations, so an unwired
    // feature fails the build instead of leaving a green guard (BC-037).

    const val FEATURE_ACTIVITY = "LvglActivity.kt"
    const val FEATURE_INPUT_PROCESSOR = "LvglInputProcessor.kt"
    const val FEATURE_GAME_SAMPLE = "GameSampleActivity.kt"
    const val FEATURE_ENGINE = "LvglEngine.kt"
    const val FEATURE_LAUNCHER = "LvglLauncherActivity.kt"
    const val FEATURE_ACCESSIBILITY_HELPER = "LvglAccessibilityHelper.kt"
    const val FEATURE_SCREEN_READER = "LvglScreenReader.kt"
    const val FEATURE_CAMERA_SAMPLE = "CameraSampleActivity.kt"
    const val FEATURE_UI_CPP = "lvgl_ui.cpp"
    const val FEATURE_PORT_CPP = "lvgl_port.cpp"

    /** Logical source key -> repository-relative path. Shared by the production
     *  guard and its canaries so the two cannot drift apart. */
    val featureSourcePaths: Map<String, String> = mapOf(
        FEATURE_ACTIVITY to "lvgl-android/src/main/java/com/lvgl/android/activity/LvglActivity.kt",
        FEATURE_INPUT_PROCESSOR to "lvgl-android/src/main/java/com/lvgl/android/input/LvglInputProcessor.kt",
        FEATURE_GAME_SAMPLE to "app/src/main/java/com/lvgl/sample/GameSampleActivity.kt",
        FEATURE_ENGINE to "lvgl-android/src/main/java/com/lvgl/android/engine/LvglEngine.kt",
        FEATURE_LAUNCHER to "lvgl-android/src/main/java/com/lvgl/android/launcher/LvglLauncherActivity.kt",
        // The helper lives in this file; the logical key names the component.
        FEATURE_ACCESSIBILITY_HELPER to
            "lvgl-android/src/main/java/com/lvgl/android/accessibility/LvglAccessibilityDelegate.kt",
        FEATURE_SCREEN_READER to
            "lvgl-android/src/main/java/com/lvgl/android/accessibility/LvglScreenReader.kt",
        FEATURE_CAMERA_SAMPLE to "app/src/main/java/com/lvgl/sample/CameraSampleActivity.kt",
        FEATURE_UI_CPP to "lvgl-android/src/main/cpp/lvgl_ui.cpp",
        FEATURE_PORT_CPP to "lvgl-android/src/main/cpp/lvgl_port.cpp",
    )

    /** Run every feature-wiring detector over one source map. Missing sources
     *  are violations, never silent skips, so a broken checkout fails closed. */
    fun detectUnwiredFeatures(sources: Map<String, String>): List<Violation> =
        detectMultiWindowWiring(sources) +
            detectGestureResultWiring(sources) +
            detectPerformanceSinkCaller(sources) +
            detectLauncherReceiverWiring(sources) +
            detectAccessibilityAnnouncementWiring(sources) +
            detectCameraPermissionWiring(sources) +
            detectUiEventBridgeWiring(sources)

    /** The activity must override both lifecycle callbacks and forward them to
     *  a MultiWindowManager it actually constructs. */
    fun detectMultiWindowWiring(sources: Map<String, String>): List<Violation> {
        val src = featureCode(sources, FEATURE_ACTIVITY) ?: return listOf(
            missingFeatureSource(FEATURE_ACTIVITY, "multi-window / PiP wiring")
        )
        val out = mutableListOf<Violation>()
        if (!MULTI_WINDOW_OVERRIDE.containsMatchIn(src)) {
            out.add(violation(FEATURE_ACTIVITY, "LvglActivity must override onMultiWindowModeChanged"))
        }
        if (!PIP_OVERRIDE.containsMatchIn(src)) {
            out.add(violation(FEATURE_ACTIVITY, "LvglActivity must override onPictureInPictureModeChanged"))
        }
        if (!MULTI_WINDOW_CONSTRUCT.containsMatchIn(src)) {
            out.add(violation(FEATURE_ACTIVITY, "LvglActivity must construct a MultiWindowManager"))
        }
        if (!MULTI_WINDOW_FORWARD.containsMatchIn(src)) {
            out.add(violation(FEATURE_ACTIVITY, "onMultiWindowModeChanged must forward to MultiWindowManager"))
        }
        if (!PIP_FORWARD.containsMatchIn(src)) {
            out.add(violation(FEATURE_ACTIVITY, "onPictureInPictureModeChanged must forward to MultiWindowManager"))
        }
        return out
    }

    /** Tap and long press are returned directly by GestureRecognizer.handle();
     *  only the queued gestures may come from consumeLastGesture(). Dropping the
     *  direct result silently swallowed every tap (BC-033). */
    fun detectGestureResultWiring(sources: Map<String, String>): List<Violation> {
        val src = featureCode(sources, FEATURE_INPUT_PROCESSOR) ?: return listOf(
            missingFeatureSource(FEATURE_INPUT_PROCESSOR, "gesture result wiring")
        )
        val out = mutableListOf<Violation>()
        if (!GESTURE_RECOGNIZER_CREATED.containsMatchIn(src)) {
            out.add(violation(FEATURE_INPUT_PROCESSOR, "input processor must create a GestureRecognizer"))
        }
        val direct = GESTURE_DIRECT_RESULT.find(src)
        if (direct == null) {
            out.add(
                violation(
                    FEATURE_INPUT_PROCESSOR,
                    "must capture GestureRecognizer.handle(...)'s direct result"
                )
            )
        } else if (!Regex("""return\s+${Regex.escape(direct.groupValues[1])}\s*\?:\s*""" +
                """recognizer\.consumeLastGesture\s*\(""").containsMatchIn(src)
        ) {
            out.add(
                violation(
                    FEATURE_INPUT_PROCESSOR,
                    "must return the direct handle() result (tap/long press) before " +
                        "falling back to consumeLastGesture()"
                )
            )
        }
        return out
    }

    /** The performance sink is fed by the engine's native frame bridge, not by
     *  an app loop: the bridge must call `onFrameRendered()` and it must be
     *  registered unconditionally when the engine is created. Registering it
     *  only when an app installs a frame callback silently stops every app that
     *  never touches `setFrameCallback()` from being measured, and feeding the
     *  sink from a UI-thread loop measures `postDelayed` ticks instead of
     *  rendered frames. */
    fun detectPerformanceSinkCaller(sources: Map<String, String>): List<Violation> {
        val src = featureCode(sources, FEATURE_ENGINE) ?: return listOf(
            missingFeatureSource(FEATURE_ENGINE, "performance monitor caller")
        )
        val out = mutableListOf<Violation>()
        if (!PERFORMANCE_FRAME_CALL.containsMatchIn(src)) {
            out.add(
                violation(
                    FEATURE_ENGINE,
                    "the frame bridge must call LvglPerformanceMonitor.onFrameRendered()"
                )
            )
        }
        if (!PERFORMANCE_BRIDGE_REGISTERED.containsMatchIn(src)) {
            out.add(
                violation(
                    FEATURE_ENGINE,
                    "initialize() must register the frame bridge unconditionally " +
                        "(nativeSetFrameCallback(nativeHandle, frameBridge), not behind " +
                        "an if)"
                )
            )
        }
        return out
    }

    /** The launcher must register its package receiver on start, unregister it
     *  on stop, listen for install/remove/change and dispatch all three app
     *  callbacks from onReceive(). */
    fun detectLauncherReceiverWiring(sources: Map<String, String>): List<Violation> {
        val src = featureCode(sources, FEATURE_LAUNCHER) ?: return listOf(
            missingFeatureSource(FEATURE_LAUNCHER, "package receiver wiring")
        )
        val out = mutableListOf<Violation>()
        if (!LAUNCHER_REGISTER.containsMatchIn(src)) {
            out.add(violation(FEATURE_LAUNCHER, "onStart must register the package receiver"))
        }
        if (!LAUNCHER_UNREGISTER.containsMatchIn(src)) {
            out.add(violation(FEATURE_LAUNCHER, "onStop must unregister the package receiver"))
        }
        listOf("ACTION_PACKAGE_ADDED", "ACTION_PACKAGE_REMOVED", "ACTION_PACKAGE_CHANGED").forEach { action ->
            if (!Regex("""Intent\.$action\b""").containsMatchIn(src)) {
                out.add(violation(FEATURE_LAUNCHER, "package receiver must listen for Intent.$action"))
            }
        }
        listOf("onPackageAdded", "onPackageRemoved", "onPackageChanged", "onAllAppsChanged").forEach { cb ->
            if (!Regex("""\b$cb\s*\(""").containsMatchIn(src)) {
                out.add(violation(FEATURE_LAUNCHER, "package receiver must dispatch the $cb callback"))
            }
        }
        return out
    }

    /** Announcements must reach a real AccessibilityEvent through
     *  LvglScreenReader; a Log.d() stub is not an announcement. */
    fun detectAccessibilityAnnouncementWiring(sources: Map<String, String>): List<Violation> {
        val helper = featureCode(sources, FEATURE_ACCESSIBILITY_HELPER) ?: return listOf(
            missingFeatureSource(FEATURE_ACCESSIBILITY_HELPER, "accessibility announcements")
        )
        val reader = featureCode(sources, FEATURE_SCREEN_READER) ?: return listOf(
            missingFeatureSource(FEATURE_SCREEN_READER, "accessibility announcements")
        )
        val out = mutableListOf<Violation>()
        if (!Regex("""object\s+LvglAccessibilityHelper\b""").containsMatchIn(helper)) {
            out.add(violation(FEATURE_ACCESSIBILITY_HELPER, "LvglAccessibilityHelper object is missing"))
        }
        val announce = ACCESSIBILITY_ANNOUNCE.find(helper)
        if (announce == null) {
            out.add(
                violation(
                    FEATURE_ACCESSIBILITY_HELPER,
                    "helper must expose announce(context, text)"
                )
            )
        } else if (!SCREEN_READER_DELEGATE.containsMatchIn(announce.value)) {
            out.add(
                violation(
                    FEATURE_ACCESSIBILITY_HELPER,
                    "announcements must delegate to LvglScreenReader, not just log"
                )
            )
        }
        if (!REAL_ACCESSIBILITY_EVENT.containsMatchIn(reader)) {
            out.add(
                violation(
                    FEATURE_SCREEN_READER,
                    "LvglScreenReader must post a real AccessibilityEvent, not just log"
                )
            )
        }
        return out
    }

    /** Opening a camera before the CAMERA grant is a SecurityException waiting
     *  to happen. The guard must be in the same function and before preview.open. */
    fun detectCameraPermissionWiring(sources: Map<String, String>): List<Violation> {
        val src = featureCode(sources, FEATURE_CAMERA_SAMPLE) ?: return listOf(
            missingFeatureSource(FEATURE_CAMERA_SAMPLE, "camera permission check")
        )
        val out = mutableListOf<Violation>()
        val open = CAMERA_OPEN.find(src)
        if (open == null) {
            out.add(violation(FEATURE_CAMERA_SAMPLE, "camera sample must open the preview"))
            return out
        }
        val functionStart = src.lastIndexOf("fun ", open.range.first)
        val beforeOpen = if (functionStart >= 0) src.substring(functionStart, open.range.first) else src
        val guard = CAMERA_GRANT_CHECK.find(beforeOpen)
        if (guard == null) {
            out.add(
                violation(
                    FEATURE_CAMERA_SAMPLE,
                    "camera sample must grant-check before preview.open()"
                )
            )
        } else {
            val afterGuard = beforeOpen.substring(guard.range.first)
            if (!Regex("""\bif\b""").containsMatchIn(beforeOpen) ||
                !Regex("""\breturn\b""").containsMatchIn(afterGuard)
            ) {
                out.add(
                    violation(
                        FEATURE_CAMERA_SAMPLE,
                        "the grant check must be an if (...) return guard before preview.open()"
                    )
                )
            }
        }
        if (!CAMERA_REQUEST_PERMISSION.containsMatchIn(src)) {
            out.add(violation(FEATURE_CAMERA_SAMPLE, "camera sample must request CAMERA when not granted"))
        }
        return out
    }

    /** Native UI node callbacks need a real JNI bridge: the builder emits via
     *  ui_emit_event() and the port forwards it to the Kotlin listener. */
    fun detectUiEventBridgeWiring(sources: Map<String, String>): List<Violation> {
        val ui = featureCode(sources, FEATURE_UI_CPP) ?: return listOf(
            missingFeatureSource(FEATURE_UI_CPP, "UI event bridge")
        )
        val port = featureCode(sources, FEATURE_PORT_CPP) ?: return listOf(
            missingFeatureSource(FEATURE_PORT_CPP, "UI event bridge")
        )
        val out = mutableListOf<Violation>()
        if (!UI_EMIT_CALL.containsMatchIn(ui)) {
            out.add(
                violation(
                    FEATURE_UI_CPP,
                    "lvgl_ui.cpp must emit node events through ui_emit_event()"
                )
            )
        }
        val definition = UI_EMIT_DEFINITION.find(port)
        if (definition == null) {
            out.add(violation(FEATURE_PORT_CPP, "lvgl_port.cpp must define ui_emit_event(...)"))
        } else {
            val body = port.substring(
                definition.range.last,
                minOf(port.length, definition.range.last + UI_EMIT_BODY_CHARS)
            )
            if (!JNI_EVENT_CALL.containsMatchIn(body) || !UI_EVENT_LISTENER.containsMatchIn(body)) {
                out.add(
                    violation(
                        FEATURE_PORT_CPP,
                        "ui_emit_event must forward events to the Kotlin listener, not be a no-op"
                    )
                )
            }
        }
        return out
    }

    // ---- v1.3.0 feature wiring guards --------------------------------------
    //
    // Camera aspect and ROM-derived motion are only real features when their
    // call paths exist: LvglActivity must install LvglMotionConfig, the engine
    // must call its native setter, native code must apply LVGL scroll throw,
    // the camera must read the active-array/crop region from a CaptureResult,
    // and the sample must consume the public aspect listener. A class existing
    // in source is never evidence that any of this is wired (BC-037).

    const val V130_ACTIVITY = "LvglActivity.kt"
    const val V130_ENGINE = "LvglEngine.kt"
    const val V130_CAMERA_PREVIEW = "LvglCameraPreview.kt"
    const val V130_CAMERA_SAMPLE = "CameraSampleActivity.kt"
    /** All framework native sources concatenated; JNI and LVGL calls may live
     *  in different translation units. */
    const val V130_NATIVE = "nativeSources"

    val v130SourcePaths: Map<String, String> = mapOf(
        V130_ACTIVITY to "lvgl-android/src/main/java/com/lvgl/android/activity/LvglActivity.kt",
        V130_ENGINE to "lvgl-android/src/main/java/com/lvgl/android/engine/LvglEngine.kt",
        V130_CAMERA_PREVIEW to
            "lvgl-android/src/main/java/com/lvgl/android/camera/LvglCameraPreview.kt",
        V130_CAMERA_SAMPLE to "app/src/main/java/com/lvgl/sample/CameraSampleActivity.kt",
    )

    /** Run every v1.3.0 wiring detector. Missing or blank sources are
     *  violations, so a broken checkout cannot read as wired. */
    fun detectV130Violations(sources: Map<String, String>): List<Violation> =
        detectMotionConfigCall(sources) +
            detectNativeMotionSetter(sources) +
            detectScrollThrowApplication(sources) +
            detectCameraAspectSource(sources) +
            detectAspectListenerSubscription(sources)

    /** ROM motion values are useless unless LvglActivity calls install(). */
    fun detectMotionConfigCall(sources: Map<String, String>): List<Violation> {
        val src = v130Code(sources, V130_ACTIVITY) ?: return listOf(
            missingV130Source(V130_ACTIVITY, "motion config wiring")
        )
        if (MOTION_CONFIG_INSTALL.containsMatchIn(src)) return emptyList()
        return listOf(
            v130Violation(
                V130_ACTIVITY,
                "LvglActivity must call LvglMotionConfig.install(context) to apply ROM motion values",
            )
        )
    }

    /** The engine must both declare the JNI setter and actually call it, and
     *  native code must define the matching export. A declaration alone is a
     *  silent no-op. */
    fun detectNativeMotionSetter(sources: Map<String, String>): List<Violation> {
        val engine = v130Code(sources, V130_ENGINE) ?: return listOf(
            missingV130Source(V130_ENGINE, "native motion setter wiring")
        )
        val native = v130Code(sources, V130_NATIVE) ?: return listOf(
            missingV130Source(V130_NATIVE, "native motion setter wiring")
        )
        val out = mutableListOf<Violation>()
        val declaration = NATIVE_MOTION_DECL.find(engine)
        if (declaration == null) {
            out.add(
                v130Violation(
                    V130_ENGINE,
                    "LvglEngine must declare external fun nativeSetMotionConfig(...)",
                )
            )
        } else if (!NATIVE_MOTION_CALL.containsMatchIn(engine.substring(declaration.range.last))) {
            out.add(
                v130Violation(
                    V130_ENGINE,
                    "nativeSetMotionConfig must be called from applyMotionConfig(), not just declared",
                )
            )
        }
        if (!JNI_MOTION_DEFINITION.containsMatchIn(native)) {
            out.add(
                v130Violation(
                    V130_NATIVE,
                    "native code must define Java_com_lvgl_android_engine_LvglEngine_nativeSetMotionConfig",
                )
            )
        }
        return out
    }

    /** LVGL's fling/scroll physics must actually be configured natively. A
     *  mention inside a comment is not an applied value. */
    fun detectScrollThrowApplication(sources: Map<String, String>): List<Violation> {
        val native = v130Code(sources, V130_NATIVE) ?: return listOf(
            missingV130Source(V130_NATIVE, "scroll throw wiring")
        )
        if (SCROLL_THROW_CALL.containsMatchIn(native)) return emptyList()
        return listOf(
            v130Violation(
                V130_NATIVE,
                "native code must call lv_indev_set_scroll_throw(...) with the ROM fling scale",
            )
        )
    }

    /** The streaming aspect must come from the active-array/crop region read
     *  in a CaptureResult callback. Output sizes alone describe the sensor,
     *  not the region actually captured (rotation/zoom). */
    fun detectCameraAspectSource(sources: Map<String, String>): List<Violation> {
        val src = v130Code(sources, V130_CAMERA_PREVIEW) ?: return listOf(
            missingV130Source(V130_CAMERA_PREVIEW, "sensor aspect source")
        )
        val out = mutableListOf<Violation>()
        if (!ACTIVE_ARRAY_KEY.containsMatchIn(src)) {
            out.add(
                v130Violation(
                    V130_CAMERA_PREVIEW,
                    "aspect must use CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE, " +
                        "not getOutputSizes()",
                )
            )
        }
        if (!CAPTURE_CALLBACK.containsMatchIn(src) || !CAPTURE_COMPLETED.containsMatchIn(src)) {
            out.add(
                v130Violation(
                    V130_CAMERA_PREVIEW,
                    "a CaptureCallback with onCaptureCompleted must publish streaming aspect changes",
                )
            )
        }
        if (!CROP_REGION_FIELD.containsMatchIn(src)) {
            out.add(
                v130Violation(
                    V130_CAMERA_PREVIEW,
                    "the CaptureResult callback must read CaptureResult.SCALER_CROP_REGION",
                )
            )
        }
        if (!DISPLAY_ASPECT_PROPERTY.containsMatchIn(src)) {
            out.add(
                v130Violation(
                    V130_CAMERA_PREVIEW,
                    "the resolved aspect must be published through the displayAspect property",
                )
            )
        }
        return out
    }

    /** The sample must consume the public listener with a real callback; a
     *  subscribe-to-nothing lambda is not wiring. */
    fun detectAspectListenerSubscription(sources: Map<String, String>): List<Violation> {
        val src = v130Code(sources, V130_CAMERA_SAMPLE) ?: return listOf(
            missingV130Source(V130_CAMERA_SAMPLE, "camera aspect listener wiring")
        )
        val call = ASPECT_LISTENER_SUBSCRIBE.find(src)
        if (call == null) {
            return listOf(
                v130Violation(
                    V130_CAMERA_SAMPLE,
                    "camera sample must subscribe via preview.setDisplayAspectListener { ... }",
                )
            )
        }
        val body = src.substring(
            call.range.last,
            minOf(src.length, call.range.last + ASPECT_LISTENER_BODY_CHARS),
        )
        if (!ASPECT_LISTENER_CALLBACK.containsMatchIn(body)) {
            return listOf(
                v130Violation(
                    V130_CAMERA_SAMPLE,
                    "the aspect listener callback must be a real lambda that updates the overlay",
                )
            )
        }
        return emptyList()
    }

    private fun v130Code(sources: Map<String, String>, key: String): String? =
        sources[key]?.takeIf { it.isNotBlank() }?.let { SourceComments.stripComments(it) }

    private fun missingV130Source(key: String, feature: String): Violation =
        v130Violation(key, "$feature source is missing or blank; cannot verify wiring")

    private fun v130Violation(file: String, reason: String): Violation =
        Violation(file = file, line = 0, text = "", reason = reason)

    private val MOTION_CONFIG_INSTALL =
        Regex("""\bLvglMotionConfig\s*\.\s*install\s*\(""")
    private val NATIVE_MOTION_DECL =
        Regex("""external\s+fun\s+nativeSetMotionConfig\s*\(""")
    private val NATIVE_MOTION_CALL = Regex("""\bnativeSetMotionConfig\s*\(""")
    private val JNI_MOTION_DEFINITION =
        Regex("""Java_com_lvgl_android_engine_LvglEngine_nativeSetMotionConfig\s*\(""")
    private val SCROLL_THROW_CALL = Regex("""\blv_indev_set_scroll_throw\s*\(""")
    private val ACTIVE_ARRAY_KEY = Regex("""\bSENSOR_INFO_ACTIVE_ARRAY_SIZE\b""")
    private val CAPTURE_CALLBACK = Regex("""\bCaptureCallback\b""")
    private val CAPTURE_COMPLETED = Regex("""\bonCaptureCompleted\s*\(""")
    private val CROP_REGION_FIELD =
        Regex("""\bCaptureResult\s*\.\s*SCALER_CROP_REGION\b""")
    private val DISPLAY_ASPECT_PROPERTY = Regex("""\bdisplayAspect\b""")
    private val ASPECT_LISTENER_SUBSCRIBE =
        Regex("""\bpreview\s*\.\s*setDisplayAspectListener\s*(?:\(|\{)""")
    private val ASPECT_LISTENER_CALLBACK = Regex("""->|previewAspect\s*=|applyPreviewLayout\s*\(""")
    private const val ASPECT_LISTENER_BODY_CHARS = 400

    private fun featureCode(sources: Map<String, String>, key: String): String? =
        sources[key]?.takeIf { it.isNotBlank() }?.let { SourceComments.stripComments(it) }

    private fun missingFeatureSource(key: String, feature: String): Violation =
        violation(key, "$feature source is missing or blank; cannot verify wiring")

    private fun violation(file: String, reason: String): Violation =
        Violation(file = file, line = 0, text = "", reason = reason)

    private val MULTI_WINDOW_OVERRIDE =
        Regex("""override\s+fun\s+onMultiWindowModeChanged\s*\(""")
    private val PIP_OVERRIDE =
        Regex("""override\s+fun\s+onPictureInPictureModeChanged\s*\(""")
    private val MULTI_WINDOW_CONSTRUCT = Regex("""MultiWindowManager\s*\(""")
    private val MULTI_WINDOW_FORWARD =
        Regex("""multiWindowManager\.onMultiWindowModeChanged\s*\(""")
    private val PIP_FORWARD =
        Regex("""multiWindowManager\.onPictureInPictureModeChanged\s*\(""")
    private val GESTURE_RECOGNIZER_CREATED = Regex("""GestureRecognizer\s*\(""")
    private val GESTURE_DIRECT_RESULT =
        Regex("""val\s+(\w+)\s*=\s*recognizer\.handle\s*\(""")
    private val PERFORMANCE_FRAME_CALL =
        Regex("""LvglPerformanceMonitor\.onFrameRendered\s*\(\s*\)""")

    /** The registration must be a bare statement. A registration guarded by
     *  `if (frameListener != null)` registers for some apps and not others, and
     *  the bridge is also the monitor's clock, so every app needs it. */
    private val PERFORMANCE_BRIDGE_REGISTERED =
        Regex("""(?m)^\s*nativeSetFrameCallback\s*\(\s*nativeHandle\s*,\s*frameBridge\s*\)\s*$""")
    private val LAUNCHER_REGISTER = Regex(
        """override\s+fun\s+onStart\s*\([^)]*\)[\s\S]{0,500}?registerReceiver\s*\(\s*packageReceiver"""
    )
    private val LAUNCHER_UNREGISTER = Regex(
        """override\s+fun\s+onStop\s*\([^)]*\)[\s\S]{0,500}?unregisterReceiver\s*\(\s*packageReceiver"""
    )
    private val ACCESSIBILITY_ANNOUNCE = Regex(
        """fun\s+announce\s*\([^)]*\)[\s\S]{0,300}?\}"""
    )
    private val SCREEN_READER_DELEGATE =
        Regex("""LvglScreenReader\.announce\s*\(\s*context\s*,\s*text\s*\)""")
    private val REAL_ACCESSIBILITY_EVENT = Regex(
        """AccessibilityEvent\.obtain\s*\([\s\S]{0,400}?sendAccessibilityEventUnchecked\s*\("""
    )
    private val CAMERA_OPEN = Regex("""preview\.open\s*\(""")
    private val CAMERA_GRANT_CHECK =
        Regex("""permissionGranted\s*\(\s*\)|checkSelfPermission\s*\(""")
    private val CAMERA_REQUEST_PERMISSION = Regex("""requestPermissions\s*\(""")
    private val UI_EMIT_CALL = Regex("""\bui_emit_event\s*\(""")
    private val UI_EMIT_DEFINITION = Regex("""void\s+ui_emit_event\s*\([^)]*\)\s*\{""")
    private const val UI_EMIT_BODY_CHARS = 800
    private val JNI_EVENT_CALL = Regex("""CallVoidMethod\s*\(""")
    private val UI_EVENT_LISTENER = Regex("""cb->event\b""")

    private val SET_CONTENT_VIEW = Regex("""\bsetContentView\s*\(""")

    /** A declaration of an app-screen id (>= 1000). */
    private val APP_SCREEN_ID =
        Regex("""(?i)\b(?:SCREEN_ID|SCREEN_[A-Z_]+)\s*=\s*(\d{4,})\b""")

    /** Declares a subclass of LvglActivity (or of another Lvgl*Activity). */
    private val LVGL_ACTIVITY_SUBCLASS = Regex(""":\s*Lvgl\w*Activity\s*\(""")
    private val STRING_LITERAL = Regex(""""([^"]*?)"""")
    private val ANNOTATION_ARGUMENT = Regex("""@\w+\s*\([^()]*$""")
    private val IGNORED_LINE = Regex(
        """(TAG =|Log\.|LvglNavigation\.pushScreen|\.java|::class|R\.string|""" +
            """\b(?:const\s+)?val\s+(?:ID|KEY|PREF)_[A-Z0-9_]*\s*=)"""
    )
    private val BUILDER_DECL = Regex("""void\s+(build_\w+_screen)\s*\([^)]*\)\s*;""")
    private val BUILDER_DEF = Regex("""void\s+(build_\w+_screen)\s*\([^)]*\)\s*\{""")
    private val TARGET_SDK = Regex("""targetSdk\s*=\s*(\d+)""")
    private val QUOTED_VALUE = Regex(""""([^"\r\n]+)"""")
    private val MINIFY = Regex("""isMinifyEnabled\s*=\s*(\w+)""")
    private val SHRINK = Regex("""isShrinkResources\s*=\s*(\w+)""")
    private val USES_PERMISSION = Regex("""<uses-permission[^>]*android:name="([^"]+)\"""")
    private val QUERIES_BLOCK = Regex("""<queries\b[^>]*>[\s\S]*?</queries>""")
    private val ACTIVITY_BLOCK = Regex("""<activity\b[^>]*/>|<activity\b[^>]*>[\s\S]*?</activity>""")
    private val INTENT_FILTER = Regex("""<intent-filter\b""")
    private val LICENSES_TEXT = Regex("""<string\s+name="licenses_text"\s*>""")
    private val MISSING_ABI_FAILURE =
        Regex("""(?is)missing[\s\S]{0,200}Write-Error|Write-Error[\s\S]{0,200}missing""")
    private const val CI_WORKFLOW = "ci.yml"
    private const val RELEASE_WORKFLOW = "release.yml"
    private val API_LEVEL = Regex("""api-level\s*:\s*(\d+)""")
    private val SMOKE_ONLY_MARKER = Regex("""SMOKE_ONLY\s*=\s*1""")
    private val CI_DYNAMIC_MARKER = Regex("""ci-dynamic\.sh""")
    private val CONTINUE_ON_ERROR = Regex("""continue-on-error""")
    private val STEP_START = Regex("""^\s*-\s+(?:name|uses)\s*:""")
    /* UI object creation in the port; lv_display_create/lv_indev_create are the
     * engine's own objects and are allowed there. */
    private val PORT_UI = Regex("""lv_(?!display_create|indev_create)\w+_create\s*\(""")

    /* ---- JNI method names resolved by name must be kept -------------------- */

    /**
     * Detect a method the native side resolves with `GetMethodID` whose
     * declaring interface, or whose implementing class, is not kept by
     * consumer-rules.pro.
     *
     * R8 renames methods. An unkept interface makes the lookup return null and
     * the callback silently never fires: the debug build works and the release
     * build loses node callbacks, launcher selection or the frame callback.
     * Keeping the interface alone is not enough either — R8 renames a lambda's
     * implementation method when nothing in Java calls it, which is exactly the
     * case for a callback that only native calls.
     *
     * @param portSource `lvgl_port.cpp`, where the lookups live.
     * @param consumerRules `consumer-rules.pro`, the keep rules shipped to apps.
     * @param kotlinSources every library `.kt` source, as path to text.
     */
    fun detectUnkeptJniMethodNames(
        portSource: String,
        consumerRules: String,
        kotlinSources: List<Pair<String, String>>,
    ): List<Violation> {
        val jniNames = JNI_METHOD_NAME.findAll(portSource).map { it.groupValues[1] }.toSet()
        if (jniNames.isEmpty()) {
            /* Fail closed: a detector that found no lookups has checked nothing. */
            return listOf(
                Violation(
                    file = PORT_FILE,
                    line = 0,
                    text = "",
                    reason = "no GetMethodID found in $PORT_FILE; the detector checked nothing",
                )
            )
        }

        /* Simple names, because a nested interface is kept as `Outer$Inner`. */
        val keptTypes = JNI_KEEP_RULE.findAll(consumerRules)
            .map { simpleTypeName(it.groupValues[1]) }
            .toSet()
        val keptImplementorIfaces = JNI_KEEP_IMPLEMENTS.findAll(consumerRules)
            .map { simpleTypeName(it.groupValues[1]) }
            .toSet()

        /* method name -> the interfaces that declare it. */
        val declaring = mutableMapOf<String, MutableList<String>>()
        kotlinSources.forEach { (_, text) ->
            val pkg = PACKAGE_DECL.find(text)?.groupValues?.get(1) ?: return@forEach
            INTERFACE_DECL.findAll(text).forEach { decl ->
                val simple = decl.groupValues[1]
                val body = interfaceBody(text, decl.range.last + 1) ?: return@forEach
                METHOD_DECL.findAll(body).forEach { method ->
                    declaring.getOrPut(method.groupValues[1]) { mutableListOf() }.add(simple)
                }
            }
            /* `pkg` is only used to make the source's own package explicit; the
             * comparison is by simple name, so it is not needed further. */
            if (pkg.isEmpty()) return@forEach
        }

        val out = mutableListOf<Violation>()
        jniNames.forEach { name ->
            val owners = declaring[name] ?: return@forEach
            /* Both are required. Keeping the interface preserves the type, but
             * R8 still renames a lambda's implementation method when nothing in
             * Java calls it, so the implementors must be kept too. */
            val covered = owners.any { it in keptTypes && it in keptImplementorIfaces }
            if (!covered) {
                out.add(
                    Violation(
                        file = PORT_FILE,
                        line = 0,
                        text = name,
                        reason = "native resolves \"$name\" by name, but consumer-rules.pro " +
                            "does not keep both the interface declaring it and its " +
                            "implementors; the release build silently loses the callback",
                    )
                )
            }
        }
        return out
    }

    private const val PORT_FILE = "lvgl_port.cpp"

    private fun simpleTypeName(fqcn: String): String =
        fqcn.substringAfterLast('.').substringAfterLast('$')

    /** The text between the braces that follow [from], or null when unbalanced. */
    private fun interfaceBody(text: String, from: Int): String? {
        val open = text.indexOf('{', from)
        if (open < 0) return null
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(open + 1, i)
                }
            }
        }
        return null
    }

    private val JNI_METHOD_NAME = Regex("""GetMethodID\s*\(\s*[\w>]+\s*,\s*"([^"]+)"""")
    private val JNI_KEEP_RULE = Regex("""-keep\s+interface\s+([\w.$]+)""")
    private val JNI_KEEP_IMPLEMENTS = Regex("""-keep\s+class\s+\*\s+implements\s+([\w.$]+)""")
    private val PACKAGE_DECL = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
    private val INTERFACE_DECL = Regex("""(?:fun\s+)?interface\s+(\w+)""")
    private val METHOD_DECL = Regex("""fun\s+(\w+)\s*\(""")
}
