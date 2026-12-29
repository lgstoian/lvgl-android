// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.guards

import com.lvgl.android.TestRepo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every method the native side resolves with `GetMethodID` must be kept by
 * consumer-rules.pro, and so must every class implementing the interface it
 * belongs to.
 *
 * This is the release-only defect class the debug build cannot show. R8 renames
 * methods; an unkept name makes `GetMethodID` return null and the callback
 * silently never fire. Keeping the interface alone is not enough: R8 renames a
 * lambda's implementation method when nothing in Java calls it, which is exactly
 * the case for a callback that only native calls. That is how the frame callback
 * shipped broken — the bridge lambda's `onFrame` became `a`, the lookup returned
 * null, and a release build lost the sweeping hand while the debug build worked.
 *
 * Detection lives in [GuardRules] so the canaries below prove it catches a
 * broken fixture and accepts a clean one.
 *
 * @breadcrumb BC-014
 * @breadcrumb BC-040
 * @guard-rule rule=jni-method-names-kept test=JniMethodNameGuardTest
 */
class JniMethodNameGuardTest {

    private val repoRoot: File = TestRepo.root

    private fun readRequired(relativePath: String): String {
        val file = File(repoRoot, relativePath)
        assertTrue("JNI keep-rule source missing: ${file.path}", file.isFile)
        val text = file.readText()
        assertTrue("JNI keep-rule source blank: ${file.path}", text.isNotBlank())
        return text
    }

    private fun librarySources(): List<Pair<String, String>> {
        val root = File(repoRoot, "lvgl-android/src/main/java")
        assertTrue("library source root missing: ${root.path}", root.isDirectory)
        val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("no library Kotlin sources found under ${root.path}", files.isNotEmpty())
        return files.map { it.path to it.readText() }
    }

    @Test
    fun everyJniMethodNameIsKept() {
        val port = readRequired("lvgl-android/src/main/cpp/lvgl_port.cpp")
        val rules = readRequired("lvgl-android/consumer-rules.pro")

        val violations = GuardRules.detectUnkeptJniMethodNames(port, rules, librarySources())

        violations.forEach {
            println("UNKEPT JNI METHOD: ${it.text} (${it.reason})")
        }
        assertEquals(
            "native resolves a method by name that consumer-rules.pro does not keep; " +
                "the release build would silently lose that callback",
            0,
            violations.size,
        )
    }

    /* ---- Canaries ------------------------------------------------------- */

    private val brokenPort = """
        static void set_frame_callback(JNIEnv* env, jobject listener) {
            jclass cls = env->GetObjectClass(listener);
            next->onFrame = env->GetMethodID(cls, "onFrame", "(F)V");
        }
    """.trimIndent()

    private val frameCallbackSource = """
        package com.lvgl.android.engine
        fun interface LvglFrameCallback {
            fun onFrame(deltaMs: Float)
        }
    """.trimIndent()

    @Test
    fun canaryDetectsAnUnkeptMethodName() {
        /* No keep rule at all: the detector must fail. */
        val violations = GuardRules.detectUnkeptJniMethodNames(
            brokenPort,
            "# no rules here",
            listOf("LvglFrameCallback.kt" to frameCallbackSource),
        )
        assertEquals(1, violations.size)
        assertEquals("onFrame", violations[0].text)
    }

    @Test
    fun canaryAcceptsAKnownGoodRule() {
        val rules = """
            -keep interface com.lvgl.android.engine.LvglFrameCallback { *; }
            -keep class * implements com.lvgl.android.engine.LvglFrameCallback { <methods>; }
        """.trimIndent()
        val violations = GuardRules.detectUnkeptJniMethodNames(
            brokenPort,
            rules,
            listOf("LvglFrameCallback.kt" to frameCallbackSource),
        )
        assertEquals(0, violations.size)
    }

    @Test
    fun canaryRejectsKeepingTheInterfaceAlone() {
        /* Keeping the interface is not enough: R8 still renames the lambda's
         * implementation method, which is the defect this guard exists for. */
        val rules = """
            -keep interface com.lvgl.android.engine.LvglFrameCallback { *; }
        """.trimIndent()
        val violations = GuardRules.detectUnkeptJniMethodNames(
            brokenPort,
            rules,
            listOf("LvglFrameCallback.kt" to frameCallbackSource),
        )
        assertEquals(1, violations.size)
    }

    @Test
    fun canaryFailsClosedWhenNoLookupIsFound() {
        /* A detector that found no lookups has checked nothing, so it must say so
         * rather than report a clean result. */
        val violations = GuardRules.detectUnkeptJniMethodNames(
            "static void nothing_here() {}",
            "-keep interface com.lvgl.android.engine.LvglFrameCallback { *; }",
            listOf("LvglFrameCallback.kt" to frameCallbackSource),
        )
        assertEquals(1, violations.size)
    }
}
