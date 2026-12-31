// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
package com.lvgl.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LvglTimelineTest {

    @Test
    fun timelineJsonCarriesTagDurationAndTrackFields() {
        val timeline = LvglTimeline(
            tag = "roll-1",
            tracks = listOf(
                LvglTrack("d0", LvglAnimProperty.ROTATION, -720f, 0f, 30, 800, LvglEasing.OUT_CUBIC),
                LvglTrack("d0f", LvglAnimProperty.VISIBILITY, 0f, 1f, startMs = 820, durationMs = 0),
            ),
        )
        val json = LvglJson.encodeTimeline(timeline)
        assertTrue(json.contains("\"tag\":\"roll-1\""))
        assertTrue(json.contains("\"duration\":830"))
        assertTrue(json.contains("\"prop\":\"rot\""))
        assertTrue(json.contains("\"ease\":\"outCubic\""))
        assertTrue(json.contains("\"node\":\"d0f\""))
        assertTrue(json.contains("\"prop\":\"vis\""))
        assertEquals(830, timeline.totalDurationMs)
    }

    @Test
    fun explicitDurationOverridesTheLastTrackEnd() {
        val timeline = LvglTimeline(
            tag = "t",
            tracks = listOf(LvglTrack("d0", LvglAnimProperty.TRANSLATE_X, 4f, 0f, 0, 100)),
            durationMs = 1000,
        )
        assertEquals(1000, timeline.totalDurationMs)
        assertTrue(LvglJson.encodeTimeline(timeline).contains("\"duration\":1000"))
    }

    @Test
    fun groupEncodesAsAGroupNodeWithLocalPivotAndChildren() {
        val node = LvglNode.Group(
            id = "die",
            x = 10f, y = 20f, widthDp = 60f, heightDp = 60f,
            children = listOf(LvglNode.Rect("pip", x = 20f, y = 20f, width = 6f, height = 6f)),
            rotationDeg = 90f,
            opacity = 180,
            visible = false,
        )
        val json = LvglJson.encode(listOf(node))
        assertTrue(json.contains("\"t\":\"group\""))
        assertTrue(json.contains("\"t\":\"rect\""))
        assertTrue(json.contains("\"rot\":90.0"))
        assertTrue(json.contains("\"opa\":180"))
        assertTrue(json.contains("\"visible\":false"))
    }

    @Test
    fun fillContainersAndGrowSpacersEncodeTheirExpansion() {
        val tree = listOf(
            LvglNode.Column(
                id = "root",
                children = listOf(LvglNode.Spacer("gap", grow = true)),
                fill = true,
            )
        )
        val json = LvglJson.encode(tree)
        assertTrue(json.contains("\"grow\":true"))
        assertTrue(json.contains("\"t\":\"spacer\""))
    }

    @Test
    fun animationEventsExposeTimelineTagAsNodeId() {
        assertEquals("roll-9", LvglUiEvent.AnimationEnd("roll-9").nodeId)
        assertEquals("roll-9", LvglUiEvent.AnimationCancelled("roll-9").nodeId)
    }
}
