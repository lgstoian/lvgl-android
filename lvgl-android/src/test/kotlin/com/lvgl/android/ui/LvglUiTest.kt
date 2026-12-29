// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests for the app-defined screen DSL and its JSON wire format.
 *
 * @breadcrumb BC-033
 */
class LvglUiTest {

    /* The registry and the listener are process-wide: reset them around every
     * test so a failing assertion cannot leak state into the next one. */
    @Before
    fun resetRegistry() {
        LvglUi.listener = null
        listOf(1000, 1001).forEach { LvglUi.unregisterScreen(it) }
    }

    @After
    fun clearRegistry() {
        resetRegistry()
    }

    @Test
    fun columnWithChildrenSerialisesToJson() {
        val scope = LvglUiScope()
        scope.column {
            label("Hello")
            button("Tap me")
        }

        val json = LvglJson.encode(scope.snapshot())

        assertTrue(json.contains("\"t\":\"column\""))
        assertTrue(json.contains("\"t\":\"label\""))
        assertTrue(json.contains("\"t\":\"button\""))
        assertTrue(json.contains("\"text\":\"Hello\""))
        assertTrue(json.contains("\"children\":["))
    }

    @Test
    fun idsAreAssignedInTreeOrder() {
        val scope = LvglUiScope()
        scope.column {
            label("A")
            row {
                label("B")
            }
        }

        val (json, assigned) = LvglJson.encodeWithIds(scope.snapshot())

        assertEquals(listOf("n0", "n1", "n2", "n3"), assignedIds(assigned))
        assertTrue(json.contains("\"id\":\"n0\""))
    }

    @Test
    fun explicitIdsDoNotCollideWithAutoIds() {
        val scope = LvglUiScope()
        scope.column {
            button("first", id = "n1")
            label("second")
            label("third")
        }

        val (_, assigned) = LvglJson.encodeWithIds(scope.snapshot())
        val ids = assignedIds(assigned)

        assertEquals(ids.distinct(), ids)
    }

    private fun assignedIds(nodes: List<LvglNode>): List<String> {
        val ids = mutableListOf<String>()
        fun walk(node: LvglNode) {
            ids.add(node.id)
            when (node) {
                is LvglNode.Column -> node.children.forEach(::walk)
                is LvglNode.Row -> node.children.forEach(::walk)
                is LvglNode.Canvas -> node.children.forEach(::walk)
                else -> Unit
            }
        }
        nodes.forEach(::walk)
        return ids
    }

    @Test
    fun stringsAreEscaped() {
        val scope = LvglUiScope()
        scope.label("He said \"hi\"\nand left")

        val json = LvglJson.encode(scope.snapshot())

        assertTrue(json.contains("\\\"hi\\\""))
        assertTrue(json.contains("\\n"))
        assertFalse("JSON must be single-line", json.contains("\n"))
    }

    @Test
    fun registerScreenRejectsBuiltInIds() {
        var thrown = false
        try {
            LvglUi.registerScreen(0) { label("nope") }
        } catch (expected: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("ids below APP_SCREEN_BASE must be rejected", thrown)
    }

    @Test
    fun eventsAreMappedFromTheWireFormat() {
        val received = mutableListOf<LvglUiEvent>()
        LvglUi.listener = LvglUiListener { _, event -> received.add(event) }

        LvglUi.receiver.onUiEvent(1000, "n1", "click", 0)
        LvglUi.receiver.onUiEvent(1000, "n2", "value", 42)
        LvglUi.receiver.onUiEvent(1000, "n3", "toggle", 1)
        LvglUi.receiver.onUiEvent(1000, "n4", "unknown", 0)

        assertEquals(3, received.size)
        assertEquals(LvglUiEvent.Click("n1"), received[0])
        assertEquals(LvglUiEvent.ValueChanged("n2", 42), received[1])
        assertEquals(LvglUiEvent.Toggled("n3", true), received[2])

        LvglUi.listener = null
    }

    @Test
    fun nodeCallbacksAreInvoked() {
        var clicks = 0
        var sliderValue = -1
        var toggleValue: Boolean? = null

        LvglUi.registerScreen(1000) {
            column {
                button("Tap", id = "btn") { clicks++ }
                slider(0, 0, 100, id = "sld", onChange = { sliderValue = it })
                toggle(false, id = "sw", onChange = { toggleValue = it })
            }
        }

        LvglUi.receiver.onUiEvent(1000, "btn", "click", 0)
        LvglUi.receiver.onUiEvent(1000, "sld", "value", 33)
        LvglUi.receiver.onUiEvent(1000, "sw", "toggle", 1)

        assertEquals(1, clicks)
        assertEquals(33, sliderValue)
        assertEquals(true, toggleValue)

        LvglUi.unregisterScreen(1000)
    }

    @Test
    fun allNodeTypesCarryTheirTypeTag() {
        val scope = LvglUiScope()
        scope.column {
            label("l")
            button("b")
            slider(5)
            toggle(true)
            checkbox("c", true)
            progress(10)
            arc(20)
            dropdown(listOf("A", "B"), 0)
            divider()
            spacer(8)
        }

        val json = LvglJson.encode(scope.snapshot())

        listOf(
            "column", "label", "button", "slider", "switch",
            "checkbox", "progress", "arc", "dropdown", "divider", "spacer",
        ).forEach { tag ->
            assertTrue("missing node type $tag", json.contains("\"t\":\"$tag\""))
        }
        assertTrue(json.contains("\"options\":[\"A\",\"B\"]"))
    }

    @Test
    fun dropdownCallbacksAreInvoked() {
        var selected = -1
        LvglUi.registerScreen(1001) {
            column {
                dropdown(listOf("A", "B", "C"), 0, id = "dd") { selected = it }
            }
        }

        LvglUi.receiver.onUiEvent(1001, "dd", "select", 2)

        assertEquals(2, selected)
        LvglUi.unregisterScreen(1001)
    }

    @Test
    fun drawingShapesSerialiseTheirGeometry() {
        val scope = LvglUiScope()
        scope.canvas(widthDp = 340, heightDp = 340, id = "face") {
            circle(170f, 170f, 160f, fill = LvglPaint.Radial(0x8FBF6A, 0x4A6B2A, 170f, 140f, 200f))
            rect(150f, 150f, 40f, 14f, radius = 3f, fill = LvglPaint.Solid(0xFFFFFF))
            line(170f, 20f, 170f, 34f, widthDp = 2f, color = 0x000000)
            arc(170f, 90f, 30f, startDeg = 200f, sweepDeg = 140f, widthDp = 5f, color = 0xB71C1C)
            polygon(listOf(170f, 60f, 176f, 170f), fill = LvglPaint.Solid(0))
            text("XII", 150f, 10f, sizeDp = 24, align = LvglTextAlign.CENTER, widthDp = 40)
        }

        val json = LvglJson.encode(scope.snapshot())

        listOf("canvas", "circle", "rect", "line", "arcshape", "polygon", "text").forEach { tag ->
            assertTrue("missing shape type $tag", json.contains("\"t\":\"$tag\""))
        }
        assertTrue(json.contains("\"w\":340"))
        assertTrue(json.contains("\"cx\":170.0"))
        assertTrue(json.contains("\"fill\":{\"k\":\"radial\""))
        assertTrue(json.contains("\"fill\":{\"k\":\"solid\",\"a\":0,\"o\":255}"))
        assertTrue(json.contains("\"points\":[170.0,60.0,176.0,170.0]"))
        assertTrue(json.contains("\"align\":\"center\""))
    }

    @Test
    fun shapePivotDefaultsToItsOwnCentre() {
        val scope = LvglUiScope()
        scope.canvas(340, 340) {
            polygon(listOf(100f, 50f, 140f, 150f))
            rect(10f, 20f, 30f, 40f)
        }

        val json = LvglJson.encode(scope.snapshot())

        /* Polygon: bounding-box centre of (100,50)-(140,150). */
        assertTrue(json.contains("\"px\":120.0"))
        assertTrue(json.contains("\"py\":100.0"))
        /* Rect: centre of (10,20) 30x40. */
        assertTrue(json.contains("\"px\":25.0"))
        assertTrue(json.contains("\"py\":40.0"))
    }

    @Test
    fun explicitPivotAndRotationSurviveEncoding() {
        val scope = LvglUiScope()
        scope.canvas(340, 340) {
            polygon(
                points = listOf(170f, 60f, 176f, 170f, 170f, 182f, 164f, 170f),
                fill = LvglPaint.Linear(0xE8E8E8, 0x8A8A8A, 170f, 60f, 170f, 182f),
                rotationDeg = 90f,
                pivotX = 170f,
                pivotY = 170f,
                id = "sec",
            )
        }

        val json = LvglJson.encode(scope.snapshot())

        /* A hand rotates about the dial centre, not its own centre. */
        assertTrue(json.contains("\"rot\":90.0"))
        assertTrue(json.contains("\"px\":170.0"))
        assertTrue(json.contains("\"py\":170.0"))
        assertTrue(json.contains("\"fill\":{\"k\":\"linear\""))
    }

    @Test
    fun updatePayloadUsesTheKeysNativeReads() {
        val json = LvglUi.updateNodeJson(
            text = null, value = null, checked = null, visible = null,
            rotationDeg = 123.4f, pivotX = null, pivotY = null, scale = null,
            color = null,
        )
        assertEquals("{\"rot\":123.4}", json)

        val both = LvglUi.updateNodeJson(
            text = "x", value = 1, checked = true, visible = false,
            rotationDeg = null, pivotX = 10f, pivotY = 20f, scale = 0.5f,
            color = 0xC0392B,
        )
        assertTrue(both.contains("\"text\":\"x\""))
        assertTrue(both.contains("\"px\":10.0"))
        assertTrue(both.contains("\"py\":20.0"))
        assertTrue(both.contains("\"scale\":0.5"))
        assertTrue(both.contains("\"c\":12597547"))
    }
}
