// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

/**
 * Minimal JSON writer for the app-screen wire format.
 *
 * Hand-rolled so the library carries no JSON dependency and the unit tests run
 * on the JVM. Only what [LvglNode] needs is supported: objects, arrays,
 * strings, integers, floats and booleans.
 *
 * @breadcrumb BC-033
 */
internal object LvglJson {

    fun escape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch < ' ') {
                    sb.append("\\u").append("%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    fun encode(nodes: List<LvglNode>): String = encodeWithIds(nodes).first

    /**
     * Encodes the tree and also returns the nodes with their final ids, so the
     * caller can build a node-id -> callback map for event dispatch.
     */
    internal fun encodeWithIds(nodes: List<LvglNode>): Pair<String, List<LvglNode>> {
        val assigned = assignNodeIds(nodes)
        val json = assigned.joinToString(",", "[", "]") { encodeNode(it) }
        return json to assigned
    }

    private fun encodeNode(node: LvglNode): String {
        val o = JsonObject()
        o.put("id", node.id)
        when (node) {
            is LvglNode.Column -> {
                o.put("t", "column")
                o.put("card", node.card)
                o.put("gap", node.gapDp)
                o.put("pad", node.padDp)
                if (node.fill) o.put("grow", true)
                o.putRaw("children", childArray(node.children))
            }
            is LvglNode.Row -> {
                o.put("t", "row")
                o.put("card", node.card)
                o.put("gap", node.gapDp)
                o.put("pad", node.padDp)
                if (node.fill) o.put("grow", true)
                o.putRaw("children", childArray(node.children))
            }
            is LvglNode.Label -> {
                o.put("t", "label")
                o.put("text", node.text)
                o.put("size", node.sizeDp)
            }
            is LvglNode.Button -> {
                o.put("t", "button")
                o.put("text", node.text)
                o.put("style", node.style.name.lowercase())
                o.put("danger", node.danger)
                o.put("fill", node.fillWidth)
            }
            is LvglNode.Slider -> {
                o.put("t", "slider")
                o.put("value", node.value)
                o.put("min", node.min)
                o.put("max", node.max)
            }
            is LvglNode.Switch -> {
                o.put("t", "switch")
                o.put("checked", node.checked)
            }
            is LvglNode.Checkbox -> {
                o.put("t", "checkbox")
                o.put("text", node.text)
                o.put("checked", node.checked)
            }
            is LvglNode.Progress -> {
                o.put("t", "progress")
                o.put("value", node.value)
                o.put("max", node.max)
            }
            is LvglNode.Arc -> {
                o.put("t", "arc")
                o.put("value", node.value)
                o.put("max", node.max)
            }
            is LvglNode.Dropdown -> {
                o.put("t", "dropdown")
                o.put("selected", node.selectedIndex)
                val opts = JsonArray()
                node.options.forEach { opts.add("\"${LvglJson.escape(it)}\"") }
                o.putRaw("options", opts.toString())
            }
            is LvglNode.Divider -> o.put("t", "divider")
            is LvglNode.Spacer -> {
                o.put("t", "spacer")
                o.put("size", node.sizeDp)
                if (node.grow) o.put("grow", true)
            }
            is LvglNode.Group -> {
                o.put("t", "group")
                o.put("x", node.x)
                o.put("y", node.y)
                o.put("w", node.widthDp)
                o.put("h", node.heightDp)
                o.put("rot", node.rotationDeg)
                o.put("px", node.pivotX)
                o.put("py", node.pivotY)
                o.put("scale", node.scale)
                o.put("opa", node.opacity)
                o.put("visible", node.visible)
                o.putRaw("children", childArray(node.children))
            }
            is LvglNode.Canvas -> {
                o.put("t", "canvas")
                o.put("w", node.widthDp)
                o.put("h", node.heightDp)
                o.put("clip", node.clip)
                o.put("clickable", node.clickable)
                o.putRaw("children", childArray(node.children))
            }
            is LvglNode.Circle -> {
                o.put("t", "circle")
                o.put("cx", node.cx)
                o.put("cy", node.cy)
                o.put("r", node.radius)
                putPaint(o, node.fill)
                putStroke(o, node.stroke, node.strokeWidthDp)
                putTransform(o, node)
            }
            is LvglNode.Rect -> {
                o.put("t", "rect")
                o.put("x", node.x)
                o.put("y", node.y)
                o.put("w", node.width)
                o.put("h", node.height)
                o.put("radius", node.radius)
                putPaint(o, node.fill)
                putStroke(o, node.stroke, node.strokeWidthDp)
                putTransform(o, node)
            }
            is LvglNode.Line -> {
                o.put("t", "line")
                o.put("x1", node.x1)
                o.put("y1", node.y1)
                o.put("x2", node.x2)
                o.put("y2", node.y2)
                o.put("sw", node.widthDp)
                o.put("c", node.color)
                o.put("rounded", node.rounded)
                putTransform(o, node)
            }
            is LvglNode.ArcShape -> {
                o.put("t", "arcshape")
                o.put("cx", node.cx)
                o.put("cy", node.cy)
                o.put("r", node.radius)
                o.put("start", node.startDeg)
                o.put("sweep", node.sweepDeg)
                o.put("sw", node.widthDp)
                o.put("c", node.color)
                o.put("rounded", node.rounded)
                putTransform(o, node)
            }
            is LvglNode.Polygon -> {
                o.put("t", "polygon")
                o.putRaw("points", pointArray(node.points))
                putPaint(o, node.fill)
                putStroke(o, node.stroke, node.strokeWidthDp)
                putTransform(o, node)
            }
            is LvglNode.Text -> {
                o.put("t", "text")
                o.put("text", node.text)
                o.put("x", node.x)
                o.put("y", node.y)
                o.put("size", node.sizeDp)
                o.put("c", node.color)
                o.put("align", node.align.name.lowercase())
                o.put("box", node.widthDp)
                putTransform(o, node)
            }
        }
        return o.toString()
    }

    /** Writes a shape's fill, or nothing when the shape has no fill. */
    private fun putPaint(o: JsonObject, paint: LvglPaint?) {
        if (paint == null) return
        val p = JsonObject()
        when (paint) {
            is LvglPaint.Solid -> {
                p.put("k", "solid")
                p.put("a", paint.color)
                p.put("o", paint.opa)
            }
            is LvglPaint.Linear -> {
                p.put("k", "linear")
                p.put("a", paint.from)
                p.put("b", paint.to)
                paint.x1?.let { p.put("x1", it) }
                paint.y1?.let { p.put("y1", it) }
                paint.x2?.let { p.put("x2", it) }
                paint.y2?.let { p.put("y2", it) }
            }
            is LvglPaint.Radial -> {
                p.put("k", "radial")
                p.put("a", paint.center)
                p.put("b", paint.edge)
                p.put("cx", paint.cx)
                p.put("cy", paint.cy)
                p.put("r", paint.radius)
            }
            is LvglPaint.Conical -> {
                p.put("k", "conical")
                p.put("a", paint.from)
                p.put("b", paint.to)
                p.put("cx", paint.cx)
                p.put("cy", paint.cy)
                p.put("n", paint.cycles)
                p.put("oa", paint.fromOpa)
                p.put("ob", paint.toOpa)
            }
        }
        o.putRaw("fill", p.toString())
    }

    /** Writes a stroke colour and width; a shape without a stroke writes neither. */
    private fun putStroke(o: JsonObject, stroke: Int?, widthDp: Float) {
        if (stroke == null || widthDp <= 0f) return
        o.put("stroke", stroke)
        o.put("sw", widthDp)
    }

    /**
     * Writes the shared shape transform.
     *
     * The pivot is absolute in canvas dp, not relative to the shape, so a hand
     * can be rotated about the dial centre without the caller doing arithmetic.
     */
    private fun putTransform(o: JsonObject, shape: LvglNode.Shape) {
        if (shape.rotationDeg != 0f) o.put("rot", shape.rotationDeg)
        o.put("px", shape.pivotX)
        o.put("py", shape.pivotY)
        if (shape.scale != 1f) o.put("scale", shape.scale)
    }

    private fun pointArray(points: List<Float>): String {
        val arr = JsonArray()
        points.forEach { arr.add(it.toString()) }
        return arr.toString()
    }

    private fun childArray(children: List<LvglNode>): String {
        val arr = JsonArray()
        children.forEach { arr.add(encodeNode(it)) }
        return arr.toString()
    }

    /** Encodes a [LvglTimeline] for the native animation engine. */
    internal fun encodeTimeline(timeline: LvglTimeline): String {
        val root = JsonObject()
        root.put("tag", timeline.tag)
        root.put("duration", timeline.totalDurationMs.coerceAtLeast(0))
        val tracks = JsonArray()
        timeline.tracks.forEach { track ->
            val t = JsonObject()
            t.put("node", track.nodeId)
            t.put("prop", track.property.wire)
            t.put("from", track.from)
            t.put("to", track.to)
            t.put("start", track.startMs.coerceAtLeast(0))
            t.put("dur", track.durationMs.coerceAtLeast(0))
            t.put("ease", track.easing.wire)
            tracks.add(t.toString())
        }
        root.putRaw("tracks", tracks.toString())
        return root.toString()
    }
}

internal class JsonObject {
    private val parts = mutableListOf<String>()

    fun put(key: String, value: String) {
        parts.add("\"${LvglJson.escape(key)}\":\"${LvglJson.escape(value)}\"")
    }

    fun put(key: String, value: Int) {
        parts.add("\"${LvglJson.escape(key)}\":$value")
    }

    /**
     * Writes a floating-point value. Kotlin's `toString` always emits a decimal
     * point ("170.0"), which the native reader's `strtod` accepts.
     */
    fun put(key: String, value: Float) {
        parts.add("\"${LvglJson.escape(key)}\":$value")
    }

    fun put(key: String, value: Boolean) {
        parts.add("\"${LvglJson.escape(key)}\":$value")
    }

    /** Insert an already-serialised JSON value (array/object) without quoting. */
    fun putRaw(key: String, raw: String) {
        parts.add("\"${LvglJson.escape(key)}\":$raw")
    }

    override fun toString(): String = parts.joinToString(",", "{", "}")
}

private class JsonArray {
    private val parts = mutableListOf<String>()

    fun add(value: String) {
        parts.add(value)
    }

    override fun toString(): String = parts.joinToString(",", "[", "]")
}
