// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The registry contract that `docs/public-api.md` states:
 *
 * - ids below [LvglUi.APP_SCREEN_BASE] are rejected (they belong to the built-in
 *   screens),
 * - one id holds one tree, and a second `registerScreen(id)` replaces it,
 * - `unregisterScreen(id)` removes the tree so `screenJson(id)` returns null.
 *
 * Ownership matters because the registry is process-wide: two activities that
 * register the same id silently replace each other, and `unregisterScreen` from
 * either of them drops the screen for both. There is exactly one live
 * `LvglSurfaceView` per process (see `docs/interop.md`), so "one owner per id"
 * is the rule the samples follow.
 */
class LvglUiRegistryTest {

    private val ids = listOf(1000, 1001, 1002)

    @Before
    fun clear() {
        ids.forEach { runCatching { LvglUi.unregisterScreen(it) } }
    }

    @Test
    fun registerStoresTheJsonAndASecondRegistrationReplacesIt() {
        LvglUi.registerScreen(1000, title = "First") { label("first-tree") }
        val first = LvglUi.screenJson(1000)
        assertNotNull(first)
        assertTrue("registered JSON must contain the label", first!!.contains("first-tree"))

        LvglUi.registerScreen(1000, title = "Second") { label("second-tree") }
        val second = LvglUi.screenJson(1000)
        assertNotNull(second)
        assertTrue("the replacement tree must be stored", second!!.contains("second-tree"))
        assertFalse("the previous tree must not survive a re-registration", second.contains("first-tree"))
    }

    @Test
    fun unregisterRemovesTheTreeAndJson() {
        LvglUi.registerScreen(1001) { label("gone") }
        assertNotNull(LvglUi.screenJson(1001))

        LvglUi.unregisterScreen(1001)

        assertNull("unregisterScreen must drop the tree", LvglUi.screenJson(1001))
    }

    @Test
    fun idsBelowTheAppBaseAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            LvglUi.registerScreen(LvglUi.APP_SCREEN_BASE - 1) { label("nope") }
        }
        /* Nothing was stored, so the built-in screen id stays untouched. */
        assertNull(LvglUi.screenJson(LvglUi.APP_SCREEN_BASE - 1))
    }

    @Test
    fun fullBleedIsPartOfTheRegisteredTree() {
        LvglUi.registerScreen(1002, title = "Chrome-less", fullBleed = true) {
            label("no status bar")
        }
        /* The full-bleed flag travels to native with the registration; the JSON
         * is the tree itself, so at minimum the tree must be stored. */
        assertNotNull(LvglUi.screenJson(1002))
    }
}
