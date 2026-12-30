// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.view

import android.content.Context
import android.content.ContextWrapper
import android.graphics.PixelFormat
import android.os.Build
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider
import com.lvgl.android.accessibility.LvglNodeAccessibilityProvider
import com.lvgl.android.activity.LvglActivity
import com.lvgl.android.engine.LvglEngine
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * SurfaceView that hosts the LVGL render surface.
 *
 * The LVGL engine is process-wide (see LvglEngine); this view only manages the
 * *display* bound to its surface. On surface recreation it re-initialises the
 * display without destroying the engine, so the current screen + theme survive.
 *
 * Ownership is token- and generation-scoped (@breadcrumb BC-001). Android can
 * deliver `surfaceDestroyed`/`onPause` for an outgoing activity *after* a newer
 * activity has bound its surface, so a callback is only allowed to unbind or
 * pause the engine while this view is still the active owner.
 */
open class LvglSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private val engine = LvglEngine.instance
    private var nativeInitialized = false

    /**
     * Distinct token for this view. [LvglEngine] compares owner identity on
     * deinit, so a different view can never release our display (nor we theirs).
     */
    private val ownerToken = Any()

    /** Generation of the last successful bind; 0 means this view never bound. */
    private var boundGeneration = 0L

    /** Once retired, late surface callbacks from this view are ignored. */
    @Volatile
    private var retired = false

    /** Only LvglActivity hosts take part in the foreground-owner check. */
    private val hostActivity: LvglActivity? = findHostActivity(context)

    /**
     * Refresh rate requested from the compositor, or 0 for "no preference".
     * Kept so a surface recreated after a configuration change is re-voted:
     * a new surface starts with the platform default rate again.
     */
    private var preferredFrameRate = 0f

    /** Mirrors registered Kotlin UI-builder nodes as virtual TalkBack views. */
    private val accessibilityProvider = LvglNodeAccessibilityProvider(context, this)

    init {
        holder.addCallback(this)
        holder.setFormat(PixelFormat.RGBA_8888)
        /* Surface sits behind window content so dialogs/permissions render on top.
         * setZOrderOnTop(true) is intentionally NOT used (it hides in-app
         * dialogs behind the LVGL surface and contributes to the ANR). */
        setZOrderMediaOverlay(false)
        setZOrderOnTop(false)
        /* Without these the host is skipped by accessibility services and the
         * node provider is never consulted. */
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityProvider.attach()
    }

    /** Virtual accessibility children of this surface; see [LvglNodeAccessibilityProvider]. */
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? = accessibilityProvider

    /**
     * Asks the compositor to run this surface at [hz] frames per second.
     *
     * Setting preferredDisplayModeId on the window (what LvglGameActivity
     * does) only asks the window manager for a display mode; the rate of the
     * rendering layer is a separate vote, and on Android 11+ the compositor
     * prefers what the surface asks for. SurfaceHolder.setFrameRate is the
     * documented way for a continuously rendering source to request its
     * rate, and the vote a ROM cannot silently drop for 'no content'.
     *
     * 0 restores the platform default (no preference). Values outside
     * 0..240 are clamped; a rate the panel does not support is simply not
     * chosen. This is a request, not a guarantee: LvglMotionConfig reports
     * the rate the panel actually runs at.
     */
    fun setPreferredFrameRate(hz: Float) {
        preferredFrameRate = if (hz.isFinite()) hz.coerceIn(0f, 240f) else 0f
        applySurfaceFrameRate()
    }

    /** Votes on the current Surface; a no-op until the surface exists. */
    private fun applySurfaceFrameRate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val surface = holder.surface
        if (!surface.isValid) return
        surface.setFrameRate(preferredFrameRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        /* Recorded because a ROM may accept and then drop the vote: a device
         * that stays at its default rate without this line was never asked. */
        Log.d(TAG, "surface frame rate request: ${preferredFrameRate}Hz")
    }

    /** Called when the surface is created; initialises the process-wide engine. */
    override fun surfaceCreated(holder: SurfaceHolder) {
        Log.d(TAG, "surfaceCreated")
        /* A genuine recreation gives this view a fresh surface lifecycle. */
        retired = false
        /* A new surface starts with the platform default rate: re-vote the
         * rate the host asked for, or a high-refresh game activity would fall
         * back to the panel's default after every surface recreation. Nothing
         * to re-vote when no preference was set. */
        if (preferredFrameRate > 0f) applySurfaceFrameRate()
        engine.initialize()
    }

    /**
     * Binds the new surface to the shared LVGL display.
     *
     * A same-size surface is rebound rather than rebuilt, so the current screen
     * and theme survive; a size change rebuilds the display. A view whose host
     * activity has been superseded, or that a newer view has retired, must not
     * bind here: that is the stale-rebind half of the lifecycle race.
     */
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (retired) {
            Log.d(TAG, "surfaceChanged ignored: retired view")
            return
        }
        val host = hostActivity
        if (host != null && !LvglActivity.isForeground(host)) {
            /* The outgoing activity's window can resize after the new activity
             * has bound (seen on real hardware). Rejecting this bind keeps the
             * newer owner — and its live screen — on the display. */
            Log.d(TAG, "surfaceChanged ignored: host is no longer foreground")
            retired = true
            return
        }
        /* A different view taking the display retires the previous one so its
         * late surfaceDestroyed/onPause cannot unbind the newer surface. */
        val previous = activeOwnerView.getAndSet(this)
        if (previous != null && previous !== this) {
            previous.retired = true
        }
        val generation = bindGeneration.incrementAndGet()
        boundGeneration = generation
        Log.d(TAG, "surfaceChanged: ${width}x${height} (gen=$generation)")
        val dpi = resources.displayMetrics.densityDpi
        /* The native side rebinds the surface to the shared display when the
         * size is unchanged, and only rebuilds on a genuine size change. */
        engine.initDisplay(ownerToken, holder.surface, width, height, dpi)
        nativeInitialized = true
        accessibilityProvider.refresh()
    }

    /** Unbinds the display when the surface goes away; the engine stays alive. */
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Log.d(TAG, "surfaceDestroyed")
        /* Prevent a late surfaceChanged from re-binding a destroyed surface. */
        retired = true
        if (isCurrentOwner() && activeOwnerView.compareAndSet(this, null)) {
            engine.deinitDisplay(ownerToken)
        } else {
            Log.d(TAG, "surfaceDestroyed ignored: stale owner")
        }
        nativeInitialized = false
    }

    /**
     * Forwards touch events to LVGL as actions 0 (down), 2 (move) and 1 (up).
     *
     * Only the primary pointer drives LVGL's single touch point: a secondary
     * finger's down/up is ignored, because forwarding `ACTION_POINTER_UP` as a
     * release would lift the primary finger while it is still down.
     *
     * Called on the UI thread by the framework; always returns `true` so the
     * view keeps receiving the rest of the gesture. Touch forwarding is not
     * owner-scoped: the view receiving the gesture is the one displaying it.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                engine.onTouchEvent(0, event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(activePointerId)
                if (index >= 0) engine.onTouchEvent(2, event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                if (event.getPointerId(index) == activePointerId) {
                    engine.onTouchEvent(1, event.getX(index), event.getY(index))
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                val index = event.findPointerIndex(activePointerId)
                if (index >= 0) engine.onTouchEvent(1, event.getX(index), event.getY(index))
                else engine.onTouchEvent(1, event.x, event.y)
                activePointerId = MotionEvent.INVALID_POINTER_ID
                /* A tap is a click as far as Android and accessibility are
                 * concerned: LVGL does the real hit-testing, but skipping
                 * performClick() hides the tap from TalkBack and from
                 * setOnClickListener(), and lint flags the view for it. */
                if (action == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    /** Reports a tap to accessibility and to any click listener. */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** Pointer id that owns LVGL's single touch point; see [onTouchEvent]. */
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    /**
     * Resumes the LVGL engine when the owning activity resumes.
     *
     * Call from the activity's `onResume`; does nothing before the display has
     * been initialised. Resuming is harmless for a stale view (it only clears
     * `paused`), so it is always forwarded while the view is live.
     */
    fun onResume() {
        if (nativeInitialized) { engine.resume() }
        accessibilityProvider.refresh()
    }

    /**
     * Pauses the LVGL engine when the owning activity pauses.
     *
     * A stale activity must never set `paused` after a newer owner has bound;
     * only the current owner is forwarded to native.
     */
    fun onPause() {
        if (!isCurrentOwner()) {
            Log.d(TAG, "onPause ignored: stale owner")
            return
        }
        engine.pause()
    }

    /**
     * Unbinds this view's display from the engine.
     *
     * The engine itself is process-wide and intentionally not destroyed here —
     * the display is only unbound, so a later activity can rebind. Call when
     * the view is removed for good (for example in `onDestroy`).
     */
    fun destroy() {
        retired = true
        if (isCurrentOwner() && activeOwnerView.compareAndSet(this, null)) {
            engine.deinitDisplay(ownerToken)
        }
        nativeInitialized = false
        accessibilityProvider.detach()
        /* The engine itself is process-wide and intentionally not destroyed
         * here — the display is only unbound, so a later activity can rebind. */
    }

    /** True only while this view holds the most recent surface bind. */
    private fun isCurrentOwner(): Boolean =
        boundGeneration != 0L &&
            boundGeneration == bindGeneration.get() &&
            activeOwnerView.get() === this

    /** Holds the private log tag and the process-wide ownership bookkeeping. */
    companion object {
        private const val TAG = "LvglSurfaceView"

        /** Monotonic bind counter; a newer generation makes older views stale. */
        private val bindGeneration = AtomicLong(0)

        /** The view that most recently bound the shared display. */
        private val activeOwnerView = AtomicReference<LvglSurfaceView?>(null)

        /** Walks ContextWrappers so an LvglActivity host is found reliably. */
        private fun findHostActivity(context: Context): LvglActivity? {
            var current: Context? = context
            while (current != null) {
                if (current is LvglActivity) return current
                current = (current as? ContextWrapper)?.baseContext
            }
            return null
        }
    }
}
