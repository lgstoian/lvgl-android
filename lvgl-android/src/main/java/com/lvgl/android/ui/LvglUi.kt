// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.ui

import com.lvgl.android.engine.LvglEngine
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Registry of app-defined LVGL screens.
 *
 * The framework ships eight built-in screens (ids `0..7`); an app registers its
 * own from [APP_SCREEN_BASE] up with [registerScreen] and then shows them with
 * `setLvglScreen(id)` exactly like a built-in screen:
 *
 * ```kotlin
 * LvglUi.registerScreen(1000, title = "Hello") {
 *     column {
 *         label("Hello from Kotlin!", sizeDp = 20)
 *         button("Tap me") { ... }
 *     }
 * }
 *
 * class HelloActivity : LvglActivity() {
 *     override fun onCreateLvgl() = setLvglScreen(1000)
 * }
 * ```
 *
 * The tree is rendered by the same native UI kit as the built-in screens, so it
 * follows the Material 3 palette and is covered by the layout lint.
 *
 * @breadcrumb BC-033
 * @do-not Do not use ids below [APP_SCREEN_BASE]; they are reserved for the
 *   built-in screens.
 */
object LvglUi {

    /** First screen id an app may register. Built-in screens occupy `0..7`. */
    const val APP_SCREEN_BASE = 1000

    /**
     * Node callbacks keyed by screen id then node id. Populated when a screen is
     * registered, because the callbacks live in Kotlin while the native side
     * only sees the serialised tree.
     */
    private val callbacks = java.util.concurrent.ConcurrentHashMap<Int, Map<String, (LvglUiEvent) -> Unit>>()

    /**
     * Id-assigned trees of registered screens. The native kit renders these, and
     * the accessibility bridge mirrors them as virtual Android views; see
     * [snapshot].
     */
    private val trees = java.util.concurrent.ConcurrentHashMap<Int, List<LvglNode>>()

    /** Internal observers (currently the accessibility bridge); LVGL thread safe. */
    private val observers = CopyOnWriteArrayList<LvglUiObserver>()

    internal val receiver = LvglUiEventReceiver { screenId, nodeId, type, value ->
        val event = when (type) {
            "click" -> LvglUiEvent.Click(nodeId)
            "value" -> LvglUiEvent.ValueChanged(nodeId, value)
            "toggle" -> LvglUiEvent.Toggled(nodeId, value != 0)
            "select" -> LvglUiEvent.Selected(nodeId, value)
            "animEnd" -> LvglUiEvent.AnimationEnd(nodeId)
            "animCancel" -> LvglUiEvent.AnimationCancelled(nodeId)
            else -> null
        }
        if (event != null) {
            callbacks[screenId]?.get(nodeId)?.invoke(event)
            currentListener?.onUiEvent(screenId, event)
        }
        observers.forEach { it.onEvent(screenId, nodeId, type, value) }
    }

    /* Written by apps on the UI thread, read by the native event receiver on
     * the LVGL thread. */
    @Volatile
    private var currentListener: LvglUiListener? = null

    /**
     * Receives taps and value changes from app-defined screens. Node callbacks
     * supplied in the DSL are always invoked; this listener is an additional
     * screen-level hook. Events are dispatched on the LVGL thread, so switch to
     * the UI thread before touching Android views.
     */
    var listener: LvglUiListener?
        get() = currentListener
        set(value) {
            currentListener = value
        }

    /**
     * Declares a screen. Re-registering the same id replaces the previous tree.
     *
     * @param id stable screen id; must be at least [APP_SCREEN_BASE].
     * @param title optional app-bar title.
     * @param showBack whether the app bar shows a back button.
     * @param fullBleed when true the screen has no status bar and no app bar:
     *   the content is the whole screen: fixed-size content (a canvas) is centred,
   *   a text column fills the width within a 16 dp gutter. Use it for a
     *   watch face, a game board or a viewfinder.
     * @param content the screen tree.
     */
    fun registerScreen(
        id: Int,
        title: String = "",
        showBack: Boolean = true,
        fullBleed: Boolean = false,
        content: LvglUiScope.() -> Unit,
    ) {
        require(id >= APP_SCREEN_BASE) { "App screen ids must be >= $APP_SCREEN_BASE (got $id)" }
        val scope = LvglUiScope()
        scope.content()
        val (json, assigned) = LvglJson.encodeWithIds(scope.snapshot())
        callbacks[id] = collectCallbacks(assigned)
        trees[id] = assigned
        /* The receiver is always installed so node callbacks work even when no
         * global listener is set. */
        LvglEngine.instance.uiEventListener = receiver
        LvglEngine.instance.registerScreen(id, title, showBack, fullBleed, json)
    }

    /** Removes a previously registered screen. */
    fun unregisterScreen(id: Int) {
        callbacks.remove(id)
        trees.remove(id)
        LvglEngine.instance.unregisterScreen(id)
    }

    /**
     * The JSON wire format of a registered screen's tree, or `null` when [id]
     * has no registered tree.
     *
     * The host-side renderer (`native-tests/lvgl_render`) consumes exactly this
     * format, so an app can render its own screen on the host while designing
     * it instead of round-tripping through a device.
     */
    fun screenJson(id: Int): String? = trees[id]?.let { LvglJson.encode(it) }

    /**
     * Read-only snapshot of the id-assigned tree of [screenId], or `null` when
     * that screen has no registered Kotlin UI-builder tree.
     *
     * The returned list is a shallow copy; [LvglNode] instances are immutable
     * data classes, so the caller cannot mutate the registered tree. Used by
     * the accessibility bridge to build virtual Android views; runtimes values
     * (checked/value/text) may have changed since registration and are tracked
     * separately by the bridge.
     */
    internal fun snapshot(screenId: Int): List<LvglNode>? = trees[screenId]?.toList()

    /** Registers an internal state observer. Safe to call from any thread. */
    internal fun addObserver(observer: LvglUiObserver) {
        observers.add(observer)
    }

    /** Removes a previously registered internal state observer. */
    internal fun removeObserver(observer: LvglUiObserver) {
        observers.remove(observer)
    }

    /**
     * Plays a native animation timeline on an already-built screen.
     *
     * The timeline is data: the toolkit ticks it on the LVGL render thread,
     * updates the LVGL objects and emits [LvglUiEvent.AnimationEnd] when the
     * final frame has been applied. The app is not called per frame.
     */
    fun playAnimation(screenId: Int, timeline: LvglTimeline) {
        LvglEngine.instance.playTimeline(screenId, LvglJson.encodeTimeline(timeline))
    }

    /** Cancels the active native timeline for [screenId], if any. */
    fun cancelAnimations(screenId: Int) {
        LvglEngine.instance.cancelTimelines(screenId)
    }

    /**
     * Updates a node of an already-built app screen.
     *
     * Only the supplied properties change; everything else keeps its value.
     * The update is marshalled to the LVGL thread, so it is safe to call from
     * any thread.
     *
     * A drawing shape can be rotated here without rebuilding the screen, which
     * is how a clock hand or a gauge needle is driven:
     *
     * ```kotlin
     * LvglUi.updateNode(1000, "sec", rotationDeg = seconds * 6f)
     * ```
     *
     * @param screenId the screen that owns the node.
     * @param nodeId the node's explicit id (see the `id` parameter of the
     *   [LvglUiScope] node builders).
     * @param rotationDeg new rotation in degrees for a
     *   [LvglNode.Shape]; the pivot set at registration time is kept.
     */
    fun updateNode(
        screenId: Int,
        nodeId: String,
        text: String? = null,
        value: Int? = null,
        checked: Boolean? = null,
        visible: Boolean? = null,
        rotationDeg: Float? = null,
        pivotX: Float? = null,
        pivotY: Float? = null,
        scale: Float? = null,
        color: Int? = null,
    ) {
        val json = updateNodeJson(text, value, checked, visible, rotationDeg, pivotX, pivotY, scale, color)
        LvglEngine.instance.updateNode(screenId, nodeId, json)
        observers.forEach {
            it.onNodeUpdated(screenId, nodeId, text, value, checked, visible)
        }
    }

    /**
     * Builds the JSON patch [updateNode] sends.
     *
     * Extracted so the wire keys are testable: the native side reads `rot`,
     * `px`, `py` and `scale`, and a typo here would make a hand silently stop
     * rotating rather than fail loudly.
     */
    internal fun updateNodeJson(
        text: String?,
        value: Int?,
        checked: Boolean?,
        visible: Boolean?,
        rotationDeg: Float?,
        pivotX: Float?,
        pivotY: Float?,
        scale: Float?,
        color: Int?,
    ): String = JsonObject().apply {
        text?.let { put("text", it) }
        value?.let { put("value", it) }
        checked?.let { put("checked", it) }
        visible?.let { put("visible", it) }
        rotationDeg?.let { put("rot", it) }
        pivotX?.let { put("px", it) }
        pivotY?.let { put("py", it) }
        scale?.let { put("scale", it) }
        color?.let { put("c", it) }
    }.toString()

    /** Flattens the node callbacks of a tree into a node-id -> handler map. */
    private fun collectCallbacks(nodes: List<LvglNode>): Map<String, (LvglUiEvent) -> Unit> {
        val map = mutableMapOf<String, (LvglUiEvent) -> Unit>()

        fun walk(list: List<LvglNode>) {
            list.forEach { node ->
                val handler: ((LvglUiEvent) -> Unit)? = when (node) {
                    is LvglNode.Button ->
                        node.onClick?.let { onClick -> { _: LvglUiEvent -> onClick() } }
                    is LvglNode.Slider ->
                        node.onChange?.let { onChange ->
                            { event: LvglUiEvent ->
                                if (event is LvglUiEvent.ValueChanged) onChange(event.value)
                            }
                        }
                    is LvglNode.Switch ->
                        node.onChange?.let { onChange ->
                            { event: LvglUiEvent ->
                                if (event is LvglUiEvent.Toggled) onChange(event.checked)
                            }
                        }
                    is LvglNode.Checkbox ->
                        node.onChange?.let { onChange ->
                            { event: LvglUiEvent ->
                                if (event is LvglUiEvent.Toggled) onChange(event.checked)
                            }
                        }
                    is LvglNode.Dropdown ->
                        node.onSelect?.let { onSelect ->
                            { event: LvglUiEvent ->
                                if (event is LvglUiEvent.Selected) onSelect(event.index)
                            }
                        }
                    is LvglNode.Canvas ->
                        node.onClick?.let { onClick -> { _: LvglUiEvent -> onClick() } }
                    else -> null
                }
                if (handler != null && node.id.isNotEmpty()) map[node.id] = handler

                when (node) {
                    is LvglNode.Column -> walk(node.children)
                    is LvglNode.Row -> walk(node.children)
                    is LvglNode.Group -> walk(node.children)
                    else -> {}
                }
            }
        }

        walk(nodes)
        return map
    }
}

/**
 * Internal state hook for framework components that mirror the UI tree, such
 * as the accessibility node provider. Callbacks run on the thread that
 * delivered the event (normally the LVGL render thread), so implementations
 * must marshal Android UI work to the main thread.
 */
internal interface LvglUiObserver {
    /** A node event arrived from native or was synthesised by the bridge. */
    fun onEvent(screenId: Int, nodeId: String, type: String, value: Int) {}

    /** [LvglUi.updateNode] changed one or more node properties. */
    fun onNodeUpdated(
        screenId: Int,
        nodeId: String,
        text: String?,
        value: Int?,
        checked: Boolean?,
        visible: Boolean?,
    ) {}
}
