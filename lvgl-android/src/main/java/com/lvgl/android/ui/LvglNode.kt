// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

/**
 * A node in an app-defined LVGL screen.
 *
 * The tree is declarative: [LvglUiScope] builds one, [LvglUi] serialises it to
 * JSON and the native UI kit renders it with the shared Material 3 palette.
 * Node ids are assigned automatically and are what [LvglUiEvent.nodeId]
 * refers to.
 *
 * @breadcrumb BC-033
 */
sealed class LvglNode {
    /** Stable id within the screen; assigned by [LvglUiScope]. */
    abstract val id: String

    /**
     * Vertical stack.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property children the stacked nodes, in order.
     * @property card whether the stack is rendered as a Material 3 filled card.
     * @property gapDp vertical gap between children in dp.
     * @property padDp inner padding in dp.
     */
    data class Column(
        override val id: String,
        val children: List<LvglNode>,
        val card: Boolean = false,
        val gapDp: Int = 8,
        val padDp: Int = 16,
        /** Grow to fill the remaining main-axis space of a flex parent. */
        val fill: Boolean = false,
    ) : LvglNode()

    /**
     * Horizontal stack.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property children the stacked nodes, in order.
     * @property card whether the stack is rendered as a Material 3 filled card.
     * @property gapDp horizontal gap between children in dp.
     * @property padDp inner padding in dp.
     */
    data class Row(
        override val id: String,
        val children: List<LvglNode>,
        val card: Boolean = false,
        val gapDp: Int = 8,
        val padDp: Int = 16,
        /** Grow to fill the remaining main-axis space of a flex parent. */
        val fill: Boolean = false,
    ) : LvglNode()

    /**
     * Single-line text.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property text the text to display.
     * @property sizeDp font size in dp.
     */
    data class Label(
        override val id: String,
        val text: String,
        val sizeDp: Int = 14,
    ) : LvglNode()

    /**
     * Material 3 button.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property text the button label.
     * @property style the Material 3 button style.
     * @property danger whether the button uses the error colour.
     * @property fillWidth whether the button expands to the available width.
     * @property onClick invoked when the button is tapped.
     */
    data class Button(
        override val id: String,
        val text: String,
        val style: LvglButtonStyle = LvglButtonStyle.FILLED,
        val danger: Boolean = false,
        val fillWidth: Boolean = false,
        val onClick: (() -> Unit)? = null,
    ) : LvglNode()

    /**
     * Material 3 slider.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property value the current value.
     * @property min the minimum value.
     * @property max the maximum value.
     * @property onChange invoked with the new value.
     */
    data class Slider(
        override val id: String,
        val value: Int,
        val min: Int = 0,
        val max: Int = 100,
        val onChange: ((Int) -> Unit)? = null,
    ) : LvglNode()

    /**
     * Material 3 switch.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property checked whether the switch is on.
     * @property onChange invoked with the new state.
     */
    data class Switch(
        override val id: String,
        val checked: Boolean,
        val onChange: ((Boolean) -> Unit)? = null,
    ) : LvglNode()

    /**
     * Material 3 checkbox.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property text the label next to the checkbox.
     * @property checked whether the checkbox is checked.
     * @property onChange invoked with the new state.
     */
    data class Checkbox(
        override val id: String,
        val text: String,
        val checked: Boolean,
        val onChange: ((Boolean) -> Unit)? = null,
    ) : LvglNode()

    /**
     * Determinate progress bar.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property value the current value.
     * @property max the maximum value.
     */
    data class Progress(
        override val id: String,
        val value: Int,
        val max: Int = 100,
    ) : LvglNode()

    /**
     * Radial gauge.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property value the current value.
     * @property max the maximum value.
     */
    data class Arc(
        override val id: String,
        val value: Int,
        val max: Int = 100,
    ) : LvglNode()

    /**
     * Single-choice dropdown.
     *
     * @property options the visible options.
     * @property selectedIndex the initially selected option.
     * @property onSelect invoked with the new index when the user picks one.
     */
    data class Dropdown(
        override val id: String,
        val options: List<String>,
        val selectedIndex: Int = 0,
        val onSelect: ((Int) -> Unit)? = null,
    ) : LvglNode()

    /**
     * 1 dp divider.
     *
     * @property id stable node id assigned when the tree is encoded.
     */
    data class Divider(override val id: String) : LvglNode()

    /**
     * Fixed-size spacer.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property sizeDp the spacer size in dp.
     */
    data class Spacer(
        override val id: String,
        val sizeDp: Int = 16,
        /** Expand along the main axis to distribute free space in a flex parent. */
        val grow: Boolean = false,
    ) : LvglNode()

    /**
     * A transformable group of canvas shapes.
     *
     * Children use coordinates relative to the group's top-left corner. The
     * whole group moves, rotates, scales and fades as one LVGL layer, which is
     * what lets an assembly such as a die body, pips and numeral animate as a
     * single object. Pivot coordinates are group-local; the default is the
     * group's centre.
     *
     * Groups are decorative and not exposed to accessibility. Animations are
     * scheduled natively with [com.lvgl.android.ui.LvglUi.playAnimation].
     *
     * @property id stable node id.
     * @property x left edge in the parent canvas/group, dp.
     * @property y top edge in the parent canvas/group, dp.
     * @property widthDp group width, dp.
     * @property heightDp group height, dp.
     * @property children shapes and nested groups.
     * @property rotationDeg initial clockwise rotation in degrees.
     * @property pivotX rotation/scale pivot, group-local dp.
     * @property pivotY rotation/scale pivot, group-local dp.
     * @property scale initial uniform scale.
     * @property opacity initial opacity, 0..255.
     * @property visible initial visibility.
     */
    data class Group(
        override val id: String,
        val x: Float,
        val y: Float,
        val widthDp: Float,
        val heightDp: Float,
        val children: List<LvglNode>,
        val rotationDeg: Float = 0f,
        val pivotX: Float = widthDp / 2f,
        val pivotY: Float = heightDp / 2f,
        val scale: Float = 1f,
        val opacity: Int = 255,
        val visible: Boolean = true,
    ) : LvglNode()

    /**
     * Absolute-coordinate drawing surface.
     *
     * Unlike [Column] and [Row], a canvas does **not** lay its children out:
     * every [Shape] child is placed by its own coordinates, in dp, with the
     * origin at the canvas's top-left corner. That is what makes dials, gauges
     * and other custom drawings expressible, and it is why the canvas is the one
     * container the layout lint does not treat as a flex parent.
     *
     * @property id stable node id assigned when the tree is encoded.
     * @property widthDp canvas width in dp.
     * @property heightDp canvas height in dp.
     * @property children the shapes, drawn in order (later shapes on top).
     * @property clip whether children outside the canvas are clipped.
     * @property clickable whether a tap anywhere on the canvas fires the
     *   canvas's click handler. Shapes are decorative, so without this a
     *   drawing cannot be tapped at all.
     *
     * @breadcrumb BC-039
     */
    data class Canvas(
        override val id: String,
        val widthDp: Int,
        val heightDp: Int,
        val children: List<LvglNode>,
        val clip: Boolean = false,
        val clickable: Boolean = false,
        val onClick: (() -> Unit)? = null,
    ) : LvglNode()

    /**
     * A shape placed on a [Canvas].
     *
     * Every shape carries its own transform so a hand, needle or pointer can be
     * rotated without rebuilding the screen.
     *
     * @property rotationDeg clockwise rotation in degrees.
     * @property pivotX rotation pivot X, in the **canvas's** dp coordinates.
     * @property pivotY rotation pivot Y, in the canvas's dp coordinates.
     * @property scale uniform scale factor; 1 is unchanged.
     */
    sealed class Shape : LvglNode() {
        abstract val rotationDeg: Float
        abstract val pivotX: Float
        abstract val pivotY: Float
        abstract val scale: Float
    }

    /**
     * Filled circle. With [fill] `null` and a [stroke] it is a ring.
     *
     * @property cx centre X in canvas dp.
     * @property cy centre Y in canvas dp.
     * @property radius radius in dp.
     * @property fill the fill paint, or `null` for no fill.
     * @property stroke stroke colour as `0xRRGGBB`, or `null` for no stroke.
     * @property strokeWidthDp stroke width in dp.
     */
    data class Circle(
        override val id: String,
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val fill: LvglPaint? = null,
        val stroke: Int? = null,
        val strokeWidthDp: Float = 0f,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = cx,
        override val pivotY: Float = cy,
        override val scale: Float = 1f,
    ) : Shape()

    /**
     * Rectangle with optional rounded corners.
     *
     * @property x left edge in canvas dp.
     * @property y top edge in canvas dp.
     * @property width width in dp.
     * @property height height in dp.
     * @property radius corner radius in dp; half the height gives a capsule.
     * @property fill the fill paint, or `null` for no fill.
     * @property stroke stroke colour as `0xRRGGBB`, or `null` for no stroke.
     * @property strokeWidthDp stroke width in dp.
     */
    data class Rect(
        override val id: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val radius: Float = 0f,
        val fill: LvglPaint? = null,
        val stroke: Int? = null,
        val strokeWidthDp: Float = 0f,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = x + width / 2f,
        override val pivotY: Float = y + height / 2f,
        override val scale: Float = 1f,
    ) : Shape()

    /**
     * Straight line segment.
     *
     * @property x1 start X in canvas dp.
     * @property y1 start Y in canvas dp.
     * @property x2 end X in canvas dp.
     * @property y2 end Y in canvas dp.
     * @property widthDp line thickness in dp.
     * @property color line colour as `0xRRGGBB`.
     * @property rounded whether the caps are rounded.
     */
    data class Line(
        override val id: String,
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val widthDp: Float = 1f,
        val color: Int = 0x000000,
        val rounded: Boolean = false,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = (x1 + x2) / 2f,
        override val pivotY: Float = (y1 + y2) / 2f,
        override val scale: Float = 1f,
    ) : Shape()

    /**
     * Circular arc, measured clockwise from 3 o'clock.
     *
     * Named `ArcShape` because [Arc] is the Material radial gauge; the two are
     * unrelated and the gauge name is part of the published API.
     *
     * @property cx centre X in canvas dp.
     * @property cy centre Y in canvas dp.
     * @property radius radius in dp.
     * @property startDeg start angle in degrees, 0 at 3 o'clock.
     * @property sweepDeg sweep in degrees; negative sweeps anticlockwise.
     * @property widthDp stroke thickness in dp.
     * @property color stroke colour as `0xRRGGBB`.
     * @property rounded whether the ends are rounded.
     */
    data class ArcShape(
        override val id: String,
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val startDeg: Float,
        val sweepDeg: Float,
        val widthDp: Float = 2f,
        val color: Int = 0x000000,
        val rounded: Boolean = false,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = cx,
        override val pivotY: Float = cy,
        override val scale: Float = 1f,
    ) : Shape()

    /**
     * Closed polygon, the shape behind hands, pointers and applied indices.
     *
     * @property points flat `x0, y0, x1, y1, ...` list in canvas dp.
     * @property fill the fill paint, or `null` for no fill.
     * @property stroke stroke colour as `0xRRGGBB`, or `null` for no stroke.
     * @property strokeWidthDp stroke width in dp.
     */
    data class Polygon(
        override val id: String,
        val points: List<Float>,
        val fill: LvglPaint? = null,
        val stroke: Int? = null,
        val strokeWidthDp: Float = 0f,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = PolygonDefaults.centreX(points),
        override val pivotY: Float = PolygonDefaults.centreY(points),
        override val scale: Float = 1f,
    ) : Shape()

    /**
     * Text placed at an absolute position on a canvas.
     *
     * @property text the text to draw.
     * @property x left edge in canvas dp.
     * @property y top edge in canvas dp.
     * @property sizeDp font size in dp; rounded to the nearest enabled font.
     * @property color text colour as `0xRRGGBB`.
     * @property align horizontal alignment within [widthDp].
     * @property widthDp the box the text is aligned inside; 0 fits the text.
     */
    data class Text(
        override val id: String,
        val text: String,
        val x: Float,
        val y: Float,
        val sizeDp: Int = 14,
        val color: Int = 0x000000,
        val align: LvglTextAlign = LvglTextAlign.LEFT,
        val widthDp: Int = 0,
        override val rotationDeg: Float = 0f,
        override val pivotX: Float = x,
        override val pivotY: Float = y,
        override val scale: Float = 1f,
    ) : Shape()
}

/** Horizontal alignment of a [LvglNode.Text] inside its box. */
enum class LvglTextAlign {
    /** Text starts at the left edge. */
    LEFT,

    /** Text is centred in the box. */
    CENTER,

    /** Text ends at the right edge. */
    RIGHT,
}

/**
 * A fill paint for a drawing shape.
 *
 * Colours are `0xRRGGBB`; [Solid.opa] and the gradient stops carry opacity
 * separately so the wire format stays integer-only.
 */
sealed class LvglPaint {
    /**
     * A flat colour.
     *
     * @property color `0xRRGGBB`.
     * @property opa opacity, 0..255.
     */
    data class Solid(val color: Int, val opa: Int = 255) : LvglPaint()

    /**
     * A two-stop linear gradient.
     *
     * Coordinates are in the parent canvas's dp space. Leave them `null` for the
     * LVGL default, which runs left to right across the shape.
     *
     * @property from colour at the start of the gradient, `0xRRGGBB`.
     * @property to colour at the end of the gradient, `0xRRGGBB`.
     */
    data class Linear(
        val from: Int,
        val to: Int,
        val x1: Float? = null,
        val y1: Float? = null,
        val x2: Float? = null,
        val y2: Float? = null,
    ) : LvglPaint()

    /**
     * A two-stop radial gradient.
     *
     * @property center colour at the centre, `0xRRGGBB`.
     * @property edge colour at [radius], `0xRRGGBB`.
     * @property cx centre X in canvas dp.
     * @property cy centre Y in canvas dp.
     * @property radius radius in dp at which [edge] is reached.
     */
    data class Radial(
        val center: Int,
        val edge: Int,
        val cx: Float,
        val cy: Float,
        val radius: Float,
    ) : LvglPaint()

    /**
     * A repeating conical gradient: a sunburst.
     *
     * [cycles] light/dark pairs are spread around the circle, which is what
     * gives a sunray dial its brushed look. Opacity is per end, so a sunburst
     * can be laid over another fill as light rays rather than as a solid disc.
     *
     * @property from colour at the start of each cycle, `0xRRGGBB`.
     * @property to colour at the middle of each cycle, `0xRRGGBB`.
     * @property cx centre X in canvas dp.
     * @property cy centre Y in canvas dp.
     * @property cycles how many light/dark pairs fit around the circle.
     * @property fromOpa opacity of [from], 0..255.
     * @property toOpa opacity of [to], 0..255.
     */
    data class Conical(
        val from: Int,
        val to: Int,
        val cx: Float,
        val cy: Float,
        val cycles: Int = 32,
        val fromOpa: Int = 255,
        val toOpa: Int = 0,
    ) : LvglPaint()
}

/** Bounding-box helpers used for a polygon's default rotation pivot. */
internal object PolygonDefaults {
    fun centreX(points: List<Float>): Float {
        if (points.size < 2) return 0f
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        var i = 0
        while (i < points.size) {
            if (points[i] < min) min = points[i]
            if (points[i] > max) max = points[i]
            i += 2
        }
        return (min + max) / 2f
    }

    fun centreY(points: List<Float>): Float {
        if (points.size < 2) return 0f
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        var i = 1
        while (i < points.size) {
            if (points[i] < min) min = points[i]
            if (points[i] > max) max = points[i]
            i += 2
        }
        return (min + max) / 2f
    }
}

/** Material 3 button styles understood by [LvglNode.Button]. */
enum class LvglButtonStyle {
    /** Filled with the primary container colour. */
    FILLED,

    /** Tonal container variant. */
    TONAL,

    /** Bordered outline style. */
    OUTLINED,

    /** Borderless text-only style. */
    TEXT,
}
