// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.engine

import android.util.Log
import android.view.Surface
import com.lvgl.android.launcher.LauncherAppListener
import com.lvgl.android.motion.LvglMotionConfig
import com.lvgl.android.perf.LvglPerformanceMonitor
import com.lvgl.android.ui.LvglUiEventReceiver

/**
 * Process-wide singleton that owns the native LVGL engine.
 *
 * The native engine (display + render thread) lives for the process lifetime.
 * An Activity "binds" its SurfaceView to the shared display via [initDisplay]
 * and releases it via [deinitDisplay]; the display itself is NOT torn down
 * between activities — the surface is merely rebound. That is what lets each
 * activity show its own screen instantly instead of rebuilding the display
 * (which used to show the previous screen and stall the UI thread).
 *
 * [deinitDisplay] takes the owning view so a *stale* surface callback from a
 * previous activity can never release the display that a newer activity just
 * bound (the activity lifecycle delivers the old `surfaceDestroyed` after the
 * new `surfaceCreated`).
 *
 * @breadcrumb BC-001
 * @breadcrumb BC-046
 * @decision ADR-002
 * @invariant activeOwner === null || activeOwner === the owner that bound the display
 * @do-not Never call shutdown() from an activity.
 * @machine-json {"scope":"process","display":"owner-scoped","rebinding":"same-size"}
 */
class LvglEngine private constructor() {

    @Volatile
    private var nativeHandle: Long = 0
    private var activeOwner: Any? = null

    /** Last pushed device-info payload, kept so a screen can be refreshed. */
    @Volatile
    private var cachedDeviceInfo: Array<String>? = null

    /** Last pushed motion payload; replayed when the native engine is created. */
    private var cachedMotionConfig: FloatArray? = null

    /**
     * App-defined screens registered so far. Kept even after they are sent to
     * native code, so they can be replayed if the engine is initialized again
     * after [shutdown].
     */
    private data class RegisteredScreen(
        val id: Int,
        val title: String,
        val showBack: Boolean,
        val fullBleed: Boolean,
        val json: String,
    )

    private val registeredScreens = mutableMapOf<Int, RegisteredScreen>()

    /**
     * Requests made before the native handle existed, applied by [initialize].
     *
     * LvglActivity sets its screen (and often its status text) in
     * onCreateLvgl(), which runs before the first surface creates the display
     * and therefore before nativeCreate() has returned a handle. Dropping
     * those requests made a cold start come up on the built-in home screen
     * instead of the app's screen. [BC-046]
     */
    @Volatile
    private var pendingScreenId: Int = -1

    @Volatile
    private var pendingStatusText: String? = null

    @Volatile
    private var pendingBattery: Pair<Int, Boolean>? = null

    /** True once the native engine object has been allocated. */
    val initialized: Boolean get() = nativeHandle != 0L

    /** Set when the native library could not be loaded; `null` otherwise. */
    var nativeLoadError: String? = null
        private set

    /**
     * Loads `liblvgl_android.so` and allocates the native engine.
     *
     * A missing or incompatible native library is reported through
     * [nativeLoadError] instead of crashing: an app can show a friendly message
     * (and the UI kit still works for apps that never call this).
     */
    @Synchronized
    fun initialize() {
        if (nativeHandle != 0L) return
        try {
            System.loadLibrary("lvgl_android")
        } catch (t: Throwable) {
            nativeLoadError = t.toString()
            Log.e(TAG, "Failed to load liblvgl_android.so", t)
            return
        }
        nativeHandle = nativeCreate()
        screenNavigator?.let { nativeSetNavCallback(nativeHandle, it) }
        uiEventListener?.let { nativeSetUiListener(nativeHandle, it) }
        launcherAppListener?.let { nativeSetLauncherListener(nativeHandle, it) }
        cachedMotionConfig?.let { nativeSetMotionConfig(nativeHandle, it) }
        cachedDeviceInfo?.let { nativePushDeviceInfo(it) }
        registeredScreens.values.forEach {
            nativeRegisterScreen(nativeHandle, it.id, it.title, it.showBack, it.fullBleed, it.json)
        }
        /* Apply the pre-handle requests: the screen first, then the status text
         * and battery that belong to it. [BC-046] */
        val requestedScreen = pendingScreenId
        if (requestedScreen >= 0) nativeSetScreen(nativeHandle, requestedScreen)
        pendingStatusText?.let { nativeSetStatusText(nativeHandle, it) }
        pendingBattery?.let { nativeSetBatteryLevel(nativeHandle, it.first, it.second) }
        /* Registered unconditionally, not only when an app installs a callback:
         * the bridge is also what feeds LvglPerformanceMonitor, so the monitor
         * must tick even for an app that never touches setFrameCallback(). */
        nativeSetFrameCallback(nativeHandle, frameBridge)
    }

    /**
     * Binds (or re-binds) [owner]'s surface as the engine's display target. The
     * first call creates the display; later calls just swap the surface.
     */
    fun initDisplay(owner: Any, surface: Surface, width: Int, height: Int, dpi: Int) {
        if (nativeHandle == 0L) return
        activeOwner = owner
        nativeInitDisplay(nativeHandle, surface, width, height, dpi)
    }

    /** Releases the surface, but only if [owner] is still the active one. */
    fun deinitDisplay(owner: Any) {
        if (nativeHandle == 0L) return
        if (activeOwner !== owner) {
            Log.d(TAG, "deinitDisplay ignored for stale owner")
            return
        }
        activeOwner = null
        nativeDeinitDisplay(nativeHandle)
    }

    /** Resumes the render thread after [pause]. Safe to call before the display exists. */
    fun resume() {
        if (nativeHandle != 0L) nativeResume(nativeHandle)
    }

    /**
     * Marks the engine paused while the surface is gone.
     *
     * The render thread deliberately keeps running: a stale pause from the
     * outgoing activity must not freeze a newly bound surface. Drawing is
     * gated on the surface being valid, so this only records the lifecycle
     * state. Safe to call any time.
     */
    fun pause() {
        if (nativeHandle != 0L) nativePause(nativeHandle)
    }

    /**
     * Full teardown for an owner that truly owns the engine (an input-method
     * service, which runs in its own process). Normal activities must use
     * [deinitDisplay] instead so the engine survives activity switches.
     *
     * The handle is cleared *before* the native teardown so a caller that reads
     * it afterwards bails out instead of using an engine that is being freed.
     * Do not call other engine methods concurrently with this one: a call that
     * already read the handle can still be in flight while native code frees it.
     */
    @Synchronized
    fun shutdown() {
        val handle = nativeHandle
        if (handle == 0L) return
        activeOwner = null
        /* Clear first: new callers stop here rather than racing the teardown. */
        nativeHandle = 0L
        /* A fresh engine must not resurrect the previous app's screen. */
        pendingScreenId = -1
        pendingStatusText = null
        pendingBattery = null
        nativeDeinitDisplay(handle)   /* stop drawing so the join is fast */
        nativeDestroy(handle)
    }

    /**
     * Forwards a touch event to LVGL.
     *
     * @param action `0` = down, `1` = up, `2` = move (the `LvglSurfaceView`
     *   action codes).
     */
    fun onTouchEvent(action: Int, x: Float, y: Float) {
        if (nativeHandle != 0L) nativeTouchEvent(nativeHandle, action, x, y)
    }

    private external fun nativeSetMotionConfig(handle: Long, values: FloatArray)

    /**
     * Pushes a ROM-adaptive motion snapshot to native code. The fixed wire
     * format (`LvglMotionConfig.WIRE_SIZE` floats: thresholds, springs, refresh
     * rate, frame interval and the sampled ROM interpolator) is defined by
     * `com.lvgl.android.motion.LvglMotionConfig`; an array of a different length
     * is ignored. Safe to call before the display exists: the values are cached
     * and replayed after [initialize], and cached natively until a display is
     * created. Call again when animation scales, the refresh rate or the
     * interpolator change.
     */
    fun applyMotionConfig(values: FloatArray) {
        if (values.size != MOTION_WIRE_SIZE) {
            Log.w(TAG, "Ignoring motion payload of size ${values.size}; expected $MOTION_WIRE_SIZE")
            return
        }
        val copy = values.copyOf()
        cachedMotionConfig = copy
        if (nativeHandle != 0L) nativeSetMotionConfig(nativeHandle, copy)
    }

    /**
     * Applies the Material 3 palette. The current screen is rebuilt so every
     * component picks up the new colours. Safe to call before the display
     * exists; the palette is cached natively.
     */
    fun applyTheme(darkMode: Boolean, palette: IntArray) {
        if (nativeHandle != 0L) nativeApplyTheme(nativeHandle, darkMode, palette)
    }

    /**
     * Requests a screen. Built-in screens are `0..7`; app-defined screens start
     * at `1000` (see `com.lvgl.android.ui.LvglUi`). The request is cached and
     * re-applied when the display is (re)created.
     */
    fun setScreen(screenId: Int) {
        /* Remember it even without a handle: a cold start sets the screen before
         * the surface exists (see [pendingScreenId]). */
        pendingScreenId = screenId
        if (nativeHandle != 0L) nativeSetScreen(nativeHandle, screenId)
    }

    /**
     * Sets the live status text for the current screen. The text is cached per
     * screen and restored if the screen is rebuilt.
     */
    fun setStatusText(text: String) {
        pendingStatusText = text
        if (nativeHandle != 0L) nativeSetStatusText(nativeHandle, text)
    }

    /**
     * Pushes the Android battery level into the native dashboard status bar.
     * Safe to call before the display exists; the value is cached natively.
     */
    fun setBatteryLevel(level: Int, charging: Boolean) {
        pendingBattery = level to charging
        if (nativeHandle != 0L) nativeSetBatteryLevel(nativeHandle, level, charging)
    }

    /**
     * Pushes the real device facts (SoC, RAM, storage, display, cameras,
     * sensors, modem, network, battery, audio, USB and Bluetooth) so the
     * dashboard device map reflects this device. Collected by
     * `com.lvgl.android.system.LvglDeviceInfo`; safe to call before the display
     * exists because the payload is cached natively and read on screen build.
     *
     * The 15 strings are passed to native code in this fixed order:
     * manufacturer, model, soc, memory, storage, display, androidVersion,
     * cameras, sensors, modem, network, batteryTech, audio, usb, bluetooth.
     */
    fun setDeviceInfo(
        manufacturer: String,
        model: String,
        soc: String,
        memory: String,
        storage: String,
        display: String,
        androidVersion: String,
        cameras: String,
        sensors: String,
        modem: String,
        network: String,
        batteryTech: String,
        audio: String,
        usb: String,
        bluetooth: String,
    ) {
        cachedDeviceInfo = arrayOf(
            manufacturer, model, soc, memory, storage, display, androidVersion,
            cameras, sensors, modem, network, batteryTech, audio, usb, bluetooth
        )
        if (nativeHandle != 0L) nativePushDeviceInfo(cachedDeviceInfo!!)
    }

    /**
     * Re-sends the last [cachedDeviceInfo] snapshot and forces the dashboard to
     * redraw so a newly granted camera permission, a camera becoming available
     * or a configuration change is visible without recreating the activity.
     * No-op before [setDeviceInfo] has been called. Safe from any thread.
     */
    fun refreshDeviceInfo() {
        val info = cachedDeviceInfo ?: return
        if (nativeHandle == 0L) return
        nativePushDeviceInfo(info)
        nativeRefreshDeviceInfo(nativeHandle)
    }

    /** JNI takes the array only as a convenience; the contract is 15 Strings. */
    private fun nativePushDeviceInfo(info: Array<String>) {
        nativeSetDeviceInfo(
            nativeHandle, info[0], info[1], info[2], info[3], info[4], info[5],
            info[6], info[7], info[8], info[9], info[10], info[11], info[12],
            info[13], info[14]
        )
    }

    /** Introspection helpers used by tests. */
    fun isDisplayReady(): Boolean =
        nativeHandle != 0L && nativeIsDisplayReady(nativeHandle)

    /** The currently shown screen id, or `-1` when the engine is not initialised. */
    fun currentScreen(): Int =
        if (nativeHandle != 0L) nativeGetScreen(nativeHandle) else -1

    /** A copy of the current framebuffer in ARGB_8888, or `null` when unavailable. */
    fun captureFrame(): IntArray? =
        if (nativeHandle != 0L) nativeCaptureFrame(nativeHandle) else null

    /** The last native error string, or an empty string when there was none. */
    fun lastError(): String =
        if (nativeHandle != 0L) nativeGetLastError(nativeHandle) ?: "" else ""

    /**
     * Runs the native layout lint on the current screen and returns a JSON
     * report (`{"issues":[{"type":"overlap|bounds|text",...}]}`). Used by the
     * dynamic test harness and instrumented tests.
     */
    fun dumpLayoutReport(): String =
        if (nativeHandle != 0L) nativeDumpLayoutReport(nativeHandle) else "{\"issues\":[]}"

    /**
     * Registers an app-defined screen (Kotlin UI builder). The JSON tree is
     * rendered by the native UI kit; see `com.lvgl.android.ui.LvglUi`.
     *
     * @param fullBleed when true the screen has no status bar and no app bar:
     *   the content is the whole screen: fixed-size content (a canvas) is centred,
   *   a text column fills the width within a 16 dp gutter. Use it for a
     *   watch face, a game board or a viewfinder.
     */
    @Synchronized
    fun registerScreen(
        id: Int,
        title: String,
        showBack: Boolean,
        fullBleed: Boolean,
        json: String,
    ) {
        registeredScreens[id] = RegisteredScreen(id, title, showBack, fullBleed, json)
        if (nativeHandle != 0L) {
            nativeRegisterScreen(nativeHandle, id, title, showBack, fullBleed, json)
        }
    }

    /** Removes a previously registered app-defined screen. */
    @Synchronized
    fun unregisterScreen(id: Int) {
        registeredScreens.remove(id)
        if (nativeHandle != 0L) nativeUnregisterScreen(nativeHandle, id)
    }

    /** Updates a node of an already-built app-defined screen. */
    fun updateNode(screenId: Int, nodeId: String, json: String) {
        if (nativeHandle != 0L) nativeUpdateNode(nativeHandle, screenId, nodeId, json)
    }

    /** Starts a native animation timeline on an app-defined screen. */
    fun playTimeline(screenId: Int, json: String) {
        if (nativeHandle != 0L) nativePlayTimeline(nativeHandle, screenId, json)
    }

    /** Cancels the active native timeline on an app-defined screen. */
    fun cancelTimelines(screenId: Int) {
        if (nativeHandle != 0L) nativeCancelTimelines(nativeHandle, screenId)
    }

    /** The app's per-frame callback, or null when none is installed. */
    @Volatile
    private var frameListener: LvglFrameCallback? = null

    /**
     * Bridges the native frame to the app callback and to
     * [LvglPerformanceMonitor], which is documented to be driven from the render
     * thread.
     *
     * A **named class**, not a lambda. The native side resolves `onFrame` by
     * name with GetMethodID, and R8 renames a lambda's implementation method
     * when nothing in Java calls it — which is exactly the case here, because
     * only native calls it. As a lambda the method became `a`, the lookup
     * returned null, and a release build never ticked while the debug build
     * worked. Kept explicitly in consumer-rules.pro.
     */
    private class FrameBridge(private val dispatch: (Float) -> Unit) : LvglFrameCallback {
        override fun onFrame(deltaMs: Float) = dispatch(deltaMs)
    }

    private val frameBridge = FrameBridge { deltaMs ->
        LvglPerformanceMonitor.onFrameRendered()
        frameListener?.onFrame(deltaMs)
    }

    /**
     * Installs a callback that runs once per rendered frame, or clears it with
     * `null`.
     *
     * The callback runs on the LVGL render thread and receives the real frame
     * delta in milliseconds, so motion driven from it is frame-rate
     * independent. It is on the path that draws the next frame, so it must
     * return promptly.
     *
     * ```kotlin
     * LvglEngine.instance.setFrameCallback { deltaMs ->
     *     LvglUi.updateNode(1000, "second", rotationDeg = seconds * 6f)
     * }
     * ```
     *
     * The native bridge is registered once, when the engine is created, so
     * clearing the callback does not unregister it: it is also what drives
     * [LvglPerformanceMonitor], and that must keep working for an app that
     * never installs a callback.
     */
    fun setFrameCallback(callback: LvglFrameCallback?) {
        frameListener = callback
    }

    /**
     * Pushes the installed-app list to the native launcher grid. Labels are the
     * visible names; packages are used when an app is tapped.
     */
    fun setLauncherApps(labels: Array<String>, packages: Array<String>) {
        if (nativeHandle != 0L) nativeSetLauncherApps(nativeHandle, labels, packages)
    }

    /**
     * Receives app taps from the native launcher grid. The callback runs on the
     * LVGL thread.
     */
    var launcherAppListener: LauncherAppListener? = null
        set(value) {
            field = value
            if (nativeHandle != 0L) nativeSetLauncherListener(nativeHandle, value)
        }

    /**
     * Receives raw events from app-defined screens. Apps should use
     * `LvglUi.listener` instead of setting this directly.
     */
    var uiEventListener: LvglUiEventReceiver? = null
        set(value) {
            field = value
            if (nativeHandle != 0L) nativeSetUiListener(nativeHandle, value)
        }

    /**
     * Receives navigation requests originating from native LVGL UI (menu card
     * taps, the back button) and system-control requests from the dashboard
     * (backlight / volume). The activity registers itself here.
     */
    interface ScreenNavigator {
        /** A native menu card was tapped; [screenId] is the requested screen. */
        fun navigateTo(screenId: Int)

        /** The native back button was tapped; pop the current activity. */
        fun navigateBack()

        /**
         * Window brightness, 0f..1f. Default no-op so a navigator that does not
         * implement the dashboard controls stays source-compatible; the native
         * bridge resolves the method optionally.
         */
        fun setBrightness(brightness: Float) {}

        /** Music-stream volume, 0..100. Default no-op. */
        fun setVolumePercent(percent: Int) {}

        /**
         * Toggle the app-local dark mode. Default no-op so a navigator that does
         * not implement theming stays source-compatible.
         */
        fun toggleDarkMode() {}

        /**
         * The built-in camera screen's Capture button was tapped. Default no-op
         * so a navigator that does not capture stills stays source-compatible.
         */
        fun captureStill() {}
    }

    /**
     * The activity that currently owns navigation and the dashboard's system
     * controls. The activity registers itself in `onCreate` and restores itself
     * in `onResume` (a destroyed child clears it).
     */
    var screenNavigator: ScreenNavigator? = null
        set(value) {
            field = value
            if (nativeHandle != 0L) nativeSetNavCallback(nativeHandle, value)
        }

    private external fun nativeSetNavCallback(handle: Long, navigator: ScreenNavigator?)
    private external fun nativeSetBatteryLevel(handle: Long, level: Int, charging: Boolean)
    private external fun nativeSetDeviceInfo(
        handle: Long,
        manufacturer: String,
        model: String,
        soc: String,
        memory: String,
        storage: String,
        display: String,
        androidVersion: String,
        cameras: String,
        sensors: String,
        modem: String,
        network: String,
        batteryTech: String,
        audio: String,
        usb: String,
        bluetooth: String
    )

    private external fun nativeRefreshDeviceInfo(handle: Long)

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeInitDisplay(handle: Long, surface: Surface, width: Int, height: Int, dpi: Int)
    private external fun nativeDeinitDisplay(handle: Long)
    private external fun nativeResume(handle: Long)
    private external fun nativePause(handle: Long)
    private external fun nativeTouchEvent(handle: Long, action: Int, x: Float, y: Float)
    private external fun nativeApplyTheme(handle: Long, darkMode: Boolean, palette: IntArray)
    private external fun nativeSetScreen(handle: Long, screenId: Int)
    private external fun nativeSetStatusText(handle: Long, text: String)
    private external fun nativeIsDisplayReady(handle: Long): Boolean
    private external fun nativeGetScreen(handle: Long): Int
    private external fun nativeCaptureFrame(handle: Long): IntArray?
    private external fun nativeGetLastError(handle: Long): String?
    private external fun nativeDumpLayoutReport(handle: Long): String
    private external fun nativeRegisterScreen(
        handle: Long, id: Int, title: String, showBack: Boolean, fullBleed: Boolean,
        json: String
    )
    private external fun nativeUnregisterScreen(handle: Long, id: Int)
    private external fun nativeUpdateNode(handle: Long, screenId: Int, nodeId: String, json: String)
    private external fun nativePlayTimeline(handle: Long, screenId: Int, json: String)
    private external fun nativeCancelTimelines(handle: Long, screenId: Int)
    private external fun nativeSetLauncherApps(handle: Long, labels: Array<String>, packages: Array<String>)
    private external fun nativeSetLauncherListener(handle: Long, listener: LauncherAppListener?)
    private external fun nativeSetUiListener(handle: Long, listener: LvglUiEventReceiver?)
    private external fun nativeSetFrameCallback(handle: Long, listener: LvglFrameCallback?)

    /**
     * Process-wide engine singleton. Safe to access from any thread; the native
     * library is loaded by [initialize], not by this property.
     */
    companion object {
        private const val TAG = "LvglEngine"
        private const val MOTION_WIRE_SIZE = LvglMotionConfig.WIRE_SIZE

        val instance: LvglEngine by lazy { LvglEngine() }
    }
}
