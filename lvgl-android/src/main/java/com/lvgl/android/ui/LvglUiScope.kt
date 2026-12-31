// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

/**
 * Kotlin DSL for declaring an LVGL screen.
 *
 * ```kotlin
 * LvglUi.registerScreen(1000, title = "Hello") {
 *     column {
 *         label("Hello, LVGL!", sizeDp = 20)
 *         button("Tap me") { ... }
 *     }
 * }
 * ```
 *
 * The scope is a tree of [LvglNode]s. It is converted to JSON and rendered by
 * the native UI kit, so the same Material 3 styling and layout lint apply as to
 * the built-in screens. Node ids are assigned automatically.
 *
 * A [column] or [row] lays its children out. A [canvas] does not: it gives the
 * [CanvasScope] shapes absolute dp coordinates, which is what dials, gauges and
 * other custom drawings need.
 *
 * @breadcrumb BC-033
 * @do-not Do not cache a scope between screens; build a fresh tree per screen.
 */
class LvglUiScope internal constructor() {

    private val children = mutableListOf<LvglNode>()

    internal fun <T : LvglNode> add(node: T): T = node.also { children.add(it) }

    internal fun snapshot(): List<LvglNode> = children.toList()

    /** Vertical stack; [card] renders it as a Material 3 filled card. */
    fun column(
        card: Boolean = false,
        gapDp: Int = 8,
        padDp: Int = 16,
        fill: Boolean = false,
        content: LvglUiScope.() -> Unit,
    ): LvglNode.Column {
        val scope = LvglUiScope()
        scope.content()
        return add(LvglNode.Column("", scope.snapshot(), card, gapDp, padDp, fill))
    }

    /** Horizontal stack; [card] renders it as a Material 3 filled card. */
    fun row(
        card: Boolean = false,
        gapDp: Int = 8,
        padDp: Int = 16,
        fill: Boolean = false,
        content: LvglUiScope.() -> Unit,
    ): LvglNode.Row {
        val scope = LvglUiScope()
        scope.content()
        return add(LvglNode.Row("", scope.snapshot(), card, gapDp, padDp, fill))
    }

    /**
     * Absolute-coordinate drawing surface.
     *
     * Children are placed by their own dp coordinates rather than by a layout,
     * so this is the container to reach for when a screen is a drawing rather
     * than a stack of controls.
     *
     * ```kotlin
     * canvas(widthDp = 340, heightDp = 340, id = "face") {
     *     circle(170f, 170f, 170f, fill = LvglPaint.Radial(0x8FBF6A, 0x4A6B2A, 170f, 170f, 170f))
     * }
     * ```
     *
     * @param widthDp canvas width in dp.
     * @param heightDp canvas height in dp.
     * @param clip whether shapes outside the canvas are clipped.
     * @param id optional stable node id.
     */
    fun canvas(
        widthDp: Int,
        heightDp: Int,
        clip: Boolean = false,
        id: String? = null,
        onClick: (() -> Unit)? = null,
        content: CanvasScope.() -> Unit,
    ): LvglNode.Canvas {
        val scope = CanvasScope()
        scope.content()
        return add(
            LvglNode.Canvas(
                id ?: "", widthDp, heightDp, scope.snapshot(), clip,
                onClick != null, onClick,
            )
        )
    }

    /** Single-line text. */
    fun label(text: String, sizeDp: Int = 14, id: String? = null): LvglNode.Label =
        add(LvglNode.Label(id ?: "", text, sizeDp))

    /** Material 3 button; the trailing lambda is the tap handler. */
    fun button(
        text: String,
        style: LvglButtonStyle = LvglButtonStyle.FILLED,
        danger: Boolean = false,
        fillWidth: Boolean = false,
        id: String? = null,
        onClick: (() -> Unit)? = null,
    ): LvglNode.Button = add(LvglNode.Button(id ?: "", text, style, danger, fillWidth, onClick))

    /** Material 3 slider; the trailing lambda receives the new value. */
    fun slider(
        value: Int,
        min: Int = 0,
        max: Int = 100,
        id: String? = null,
        onChange: ((Int) -> Unit)? = null,
    ): LvglNode.Slider = add(LvglNode.Slider(id ?: "", value, min, max, onChange))

    /** Material 3 switch; the trailing lambda receives the new state. */
    fun toggle(
        checked: Boolean,
        id: String? = null,
        onChange: ((Boolean) -> Unit)? = null,
    ): LvglNode.Switch = add(LvglNode.Switch(id ?: "", checked, onChange))

    /** Material 3 checkbox; the trailing lambda receives the new state. */
    fun checkbox(
        text: String,
        checked: Boolean,
        id: String? = null,
        onChange: ((Boolean) -> Unit)? = null,
    ): LvglNode.Checkbox = add(LvglNode.Checkbox(id ?: "", text, checked, onChange))

    /** Determinate progress bar. */
    fun progress(value: Int, max: Int = 100, id: String? = null): LvglNode.Progress =
        add(LvglNode.Progress(id ?: "", value, max))

    /** Radial gauge. */
    fun arc(value: Int, max: Int = 100, id: String? = null): LvglNode.Arc =
        add(LvglNode.Arc(id ?: "", value, max))

    /** Single-choice dropdown; the trailing lambda receives the selected index. */
    fun dropdown(
        options: List<String>,
        selectedIndex: Int = 0,
        id: String? = null,
        onSelect: ((Int) -> Unit)? = null,
    ): LvglNode.Dropdown = add(LvglNode.Dropdown(id ?: "", options, selectedIndex, onSelect))

    /** 1 dp divider. */
    fun divider(id: String? = null): LvglNode.Divider = add(LvglNode.Divider(id ?: ""))

    /**
     * Spacer. With [grow] it expands along the parent's main axis, which is how
     * a column pushes a footer to the bottom or centres a block vertically.
     */
    fun spacer(sizeDp: Int = 16, id: String? = null, grow: Boolean = false): LvglNode.Spacer =
        add(LvglNode.Spacer(id ?: "", sizeDp, grow))
}

/**
 * Builder for the shapes inside a [LvglUiScope.canvas].
 *
 * Every shape takes `rotationDeg` plus an optional `pivotX`/`pivotY` in **canvas**
 * dp coordinates, so a hand can be rotated about a point that is not its own
 * centre without arithmetic at the call site:
 *
 * ```kotlin
 * polygon(
 *     points = listOf(170f, 60f, 176f, 170f, 170f, 182f, 164f, 170f),
 *     fill = LvglPaint.Linear(0xE8E8E8, 0x8A8A8A, 170f, 60f, 170f, 182f),
 *     pivotX = 170f, pivotY = 170f,
 *     id = "sec",
 * )
 * ```
 *
 * Omit the pivot to rotate a shape about its own centre.
 */
class CanvasScope internal constructor() {

    private val children = mutableListOf<LvglNode>()

    internal fun <T : LvglNode> add(node: T): T = node.also { children.add(it) }

    internal fun snapshot(): List<LvglNode> = children.toList()

    /**
     * A transformable group inside a canvas. Children use group-local dp
     * coordinates. The group is the unit that native timelines translate,
     * rotate, scale and fade.
     */
    fun group(
        x: Float,
        y: Float,
        widthDp: Float,
        heightDp: Float,
        id: String? = null,
        rotationDeg: Float = 0f,
        pivotX: Float = widthDp / 2f,
        pivotY: Float = heightDp / 2f,
        scale: Float = 1f,
        opacity: Int = 255,
        visible: Boolean = true,
        content: CanvasScope.() -> Unit,
    ): LvglNode.Group {
        val scope = CanvasScope()
        scope.content()
        return add(
            LvglNode.Group(
                id ?: "", x, y, widthDp, heightDp, scope.snapshot(),
                rotationDeg, pivotX, pivotY, scale, opacity, visible,
            )
        )
    }

    /** Filled circle, or a ring when [fill] is `null` and [stroke] is set. */
    fun circle(
        cx: Float,
        cy: Float,
        radius: Float,
        fill: LvglPaint? = null,
        stroke: Int? = null,
        strokeWidthDp: Float = 0f,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.Circle = add(
        LvglNode.Circle(
            id ?: "", cx, cy, radius, fill, stroke, strokeWidthDp,
            rotationDeg, pivotX ?: cx, pivotY ?: cy, scale,
        )
    )

    /** Rectangle with optional rounded corners. */
    fun rect(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float = 0f,
        fill: LvglPaint? = null,
        stroke: Int? = null,
        strokeWidthDp: Float = 0f,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.Rect = add(
        LvglNode.Rect(
            id ?: "", x, y, width, height, radius, fill, stroke, strokeWidthDp,
            rotationDeg, pivotX ?: (x + width / 2f), pivotY ?: (y + height / 2f), scale,
        )
    )

    /** Straight line segment. */
    fun line(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        widthDp: Float = 1f,
        color: Int = 0x000000,
        rounded: Boolean = false,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.Line = add(
        LvglNode.Line(
            id ?: "", x1, y1, x2, y2, widthDp, color, rounded,
            rotationDeg, pivotX ?: ((x1 + x2) / 2f), pivotY ?: ((y1 + y2) / 2f), scale,
        )
    )

    /** Circular arc measured clockwise from 3 o'clock. */
    fun arc(
        cx: Float,
        cy: Float,
        radius: Float,
        startDeg: Float,
        sweepDeg: Float,
        widthDp: Float = 2f,
        color: Int = 0x000000,
        rounded: Boolean = false,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.ArcShape = add(
        LvglNode.ArcShape(
            id ?: "", cx, cy, radius, startDeg, sweepDeg, widthDp, color, rounded,
            rotationDeg, pivotX ?: cx, pivotY ?: cy, scale,
        )
    )

    /** Closed polygon; [points] is a flat `x0, y0, x1, y1, ...` list. */
    fun polygon(
        points: List<Float>,
        fill: LvglPaint? = null,
        stroke: Int? = null,
        strokeWidthDp: Float = 0f,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.Polygon = add(
        LvglNode.Polygon(
            id ?: "", points, fill, stroke, strokeWidthDp,
            rotationDeg,
            pivotX ?: PolygonDefaults.centreX(points),
            pivotY ?: PolygonDefaults.centreY(points),
            scale,
        )
    )

    /** Text at an absolute position; [widthDp] of 0 fits the text. */
    fun text(
        text: String,
        x: Float,
        y: Float,
        sizeDp: Int = 14,
        color: Int = 0x000000,
        align: LvglTextAlign = LvglTextAlign.LEFT,
        widthDp: Int = 0,
        rotationDeg: Float = 0f,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float = 1f,
        id: String? = null,
    ): LvglNode.Text = add(
        LvglNode.Text(
            id ?: "", text, x, y, sizeDp, color, align, widthDp,
            rotationDeg, pivotX ?: x, pivotY ?: y, scale,
        )
    )
}

/** Assigns stable `n0`, `n1`, ... ids to every node, in tree order. Explicit
 * ids supplied through the DSL are preserved and never reused by an auto id. */
internal fun assignNodeIds(nodes: List<LvglNode>): List<LvglNode> {
    /* Reserve explicit ids first: an auto id assigned earlier in the walk must
     * not collide with an explicit id that appears later. */
    val reserved = mutableSetOf<String>()
    fun collect(node: LvglNode) {
        if (node.id.isNotEmpty()) reserved.add(node.id)
        when (node) {
            is LvglNode.Column -> node.children.forEach(::collect)
            is LvglNode.Row -> node.children.forEach(::collect)
            is LvglNode.Canvas -> node.children.forEach(::collect)
            is LvglNode.Group -> node.children.forEach(::collect)
            else -> Unit
        }
    }
    nodes.forEach(::collect)

    var counter = 0
    fun nextId(): String {
        while (true) {
            val id = "n${counter++}"
            if (id !in reserved) return id
        }
    }
    fun walk(node: LvglNode): LvglNode = when (node) {
        is LvglNode.Column ->
            node.copy(id = node.id.ifEmpty { nextId() }, children = node.children.map(::walk))
        is LvglNode.Row ->
            node.copy(id = node.id.ifEmpty { nextId() }, children = node.children.map(::walk))
        is LvglNode.Canvas ->
            node.copy(id = node.id.ifEmpty { nextId() }, children = node.children.map(::walk))
        is LvglNode.Group ->
            node.copy(id = node.id.ifEmpty { nextId() }, children = node.children.map(::walk))
        is LvglNode.Label -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Button -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Slider -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Switch -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Checkbox -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Progress -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Arc -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Dropdown -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Divider -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Spacer -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Circle -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Rect -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Line -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.ArcShape -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Polygon -> node.copy(id = node.id.ifEmpty { nextId() })
        is LvglNode.Text -> node.copy(id = node.id.ifEmpty { nextId() })
    }
    return nodes.map(::walk)
}
