// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

/** Properties a native [LvglTimeline] track can animate on a node. */
enum class LvglAnimProperty(val wire: String) {
    /** Horizontal offset from the node's built position, dp. */
    TRANSLATE_X("x"),

    /** Vertical offset from the node's built position, dp. */
    TRANSLATE_Y("y"),

    /** Clockwise rotation in degrees. */
    ROTATION("rot"),

    /** Uniform scale, 1 = built size. */
    SCALE("scale"),

    /** Opacity, 0..255. */
    OPACITY("opa"),

    /** Visibility, > 0.5 shows the node. Discrete: applied at [LvglTrack.startMs]. */
    VISIBILITY("vis"),
}

/** Easing curves implemented by the native timeline engine. */
enum class LvglEasing(val wire: String) {
    LINEAR("linear"),
    OUT_QUAD("outQuad"),
    OUT_CUBIC("outCubic"),
    IN_OUT_SINE("inOutSine"),
    OUT_BACK("outBack"),
    OUT_BOUNCE("outBounce"),
}

/**
 * One animated property of one node in a [LvglTimeline].
 *
 * Tracks are independent, so a die can move, spin and scale on different
 * schedules. Multiple tracks on the same node and property run in list order:
 * a later track takes over once its start time is reached, which lets a bounce
 * be expressed as consecutive tracks without reading values back from native.
 *
 * @property nodeId id of the group/shape being animated.
 * @property property property to animate.
 * @property from start value (ignored for [LvglAnimProperty.VISIBILITY]).
 * @property to end value.
 * @property startMs delay before this track starts.
 * @property durationMs track duration; 0 applies [to] immediately.
 * @property easing easing curve for normalized track progress.
 */
data class LvglTrack(
    val nodeId: String,
    val property: LvglAnimProperty,
    val from: Float,
    val to: Float,
    val startMs: Int = 0,
    val durationMs: Int = 0,
    val easing: LvglEasing = LvglEasing.OUT_CUBIC,
)

/**
 * A native animation timeline.
 *
 * [LvglUi.playAnimation] sends it once; the native side interpolates every
 * track on the LVGL render thread and emits [LvglUiEvent.AnimationEnd] with
 * [tag] after the last frame has been applied. No Kotlin code runs per frame.
 *
 * @property tag identifier returned in the completion event.
 * @property tracks property tracks. Order matters only for tracks targeting
 *   the same node and property at overlapping times.
 * @property durationMs optional explicit total duration; defaults to the last
 *   track's end.
 */
data class LvglTimeline(
    val tag: String,
    val tracks: List<LvglTrack>,
    val durationMs: Int? = null,
) {
    /** Total timeline length in milliseconds. */
    val totalDurationMs: Int
        get() = durationMs ?: tracks.maxOfOrNull { it.startMs + it.durationMs } ?: 0
}
