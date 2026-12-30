// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.perf

import android.util.Log
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight frame-rate and frame-time monitor for LVGL rendering.
 *
 * Call [start] once rendering begins, [onFrameRendered] once per frame and
 * [stop] when rendering ends. The monitor logs one line per second with the
 * current FPS and frame-time statistics, and exposes the same values through
 * [getFps], [getFrameCount] and [getStats].
 *
 * [onFrameRendered] is the public sink, and the engine drives it: the
 * native frame bridge calls it on the render thread once per rendered frame,
 * before the app's own [com.lvgl.android.engine.LvglEngine.setFrameCallback]
 * listener runs. An app does not have to feed it. A host that renders LVGL
 * without creating an engine display (for example a test harness) can still
 * call the sink itself from its own loop.
 *
 * The first frame after [start] is a **warm-up**: it seeds the frame clock and
 * is not counted. [start] usually runs before the first surface frame exists
 * (an activity's `onCreate`), so that delta is the screen build - seconds, not
 * a frame time - and counting it would inflate the average and the maximum of
 * every run.
 *
 * A gap of a second or more is a **stall**, not a frame interval: the frame is
 * still counted but its interval is reported separately (`stalls`), so a screen
 * build, a GC pause or a doze does not distort `avgFrameTimeMs` /
 * `maxFrameTimeMs`.
 *
 * @breadcrumb BC-042
 *
 * Threading: [onFrameRendered] runs on the render thread and must stay cheap,
 * so the hot path takes no lock. [start], [stop] and [resetStats] are meant to
 * be called from the UI thread and publish their values through [running],
 * which the hot path reads first: the write of `true` happens last, so the
 * reset cannot race the first frame. [getStats] and [getFps] may be read from
 * any thread. This is a debugging aid, not a production profiler.
 */
object LvglPerformanceMonitor {

    private val frameCount = AtomicLong(0)

    /* Written by start()/stop()/resetStats() and read/written by the render
     * thread. Volatile so a read from the UI thread (getStats) sees the last
     * published value; the hot path still takes no lock. */
    @Volatile private var windowFrameCount = 0L
    @Volatile private var lastFpsTime = SystemClock.elapsedRealtime()
    @Volatile private var lastFps = 0
    @Volatile private var frameTimeSum = 0L
    @Volatile private var frameTimeCount = 0
    @Volatile private var minFrameTime = Long.MAX_VALUE
    @Volatile private var maxFrameTime = 0L
    @Volatile private var lastFrameTime = SystemClock.elapsedRealtimeNanos()

    /* Written last by start() and first by stop(): the volatile write/read is
     * the barrier that publishes the reset fields to the render thread. */
    @Volatile private var running = false

    /* Consumed by the first onFrameRendered() after start(); see the KDoc. */
    @Volatile private var needWarmup = true

    /* A gap this large is an engine stall (screen build, GC, doze), not a frame
     * interval. The frame still counts, but its interval is reported as a stall
     * instead of polluting min/avg/max. */
    private const val STALL_THRESHOLD_MS = 1_000L
    @Volatile private var stallCount = 0L

    /** Starts a new measurement window and resets the frame counter and statistics. */
    @Synchronized
    fun start() {
        val now = SystemClock.elapsedRealtime()
        lastFpsTime = now
        lastFrameTime = SystemClock.elapsedRealtimeNanos()
        frameCount.set(0)
        windowFrameCount = 0L
        lastFps = 0
        frameTimeSum = 0L
        frameTimeCount = 0
        minFrameTime = Long.MAX_VALUE
        maxFrameTime = 0L
        stallCount = 0L
        needWarmup = true
        running = true
        Log.i(TAG, "Performance monitor started")
    }

    /** Stops the monitor and logs the total frame count. */
    @Synchronized
    fun stop() {
        running = false
        Log.i(TAG, "Performance monitor stopped. Total frames: ${frameCount.get()}")
    }

    /**
     * Records one rendered frame.
     *
     * Does nothing unless [start] has been called. Called once per frame from
     * the render thread.
     */
    fun onFrameRendered() {
        if (!running) return
        val now = SystemClock.elapsedRealtimeNanos()
        if (needWarmup) {
            /* Seed only: the first frame after start() spans the screen build,
             * not a frame, so it must not enter the statistics. */
            lastFrameTime = now
            needWarmup = false
            return
        }
        val frameTimeNs = now - lastFrameTime
        lastFrameTime = now
        val frameTimeMs = frameTimeNs / 1_000_000
        frameCount.incrementAndGet()
        windowFrameCount++
        if (frameTimeMs >= STALL_THRESHOLD_MS) {
            /* The frame was rendered, but nothing was produced for this long:
             * keep it out of the frame-time statistics. */
            stallCount++
            return
        }
        frameTimeSum += frameTimeMs
        frameTimeCount++
        if (frameTimeMs < minFrameTime) minFrameTime = frameTimeMs
        if (frameTimeMs > maxFrameTime) maxFrameTime = frameTimeMs

        val elapsed = SystemClock.elapsedRealtime() - lastFpsTime
        if (elapsed >= 1000) {
            /* Count only the frames rendered in this window, not the cumulative
             * total, otherwise the reported FPS grows every second. */
            val frames = windowFrameCount
            lastFps = (frames * 1000 / elapsed).toInt()
            val avgFrameTime = if (frameTimeCount > 0) frameTimeSum / frameTimeCount else 0
            Log.i(TAG, "FPS: $lastFps | Avg: ${avgFrameTime}ms | Min: ${minFrameTime}ms | Max: ${maxFrameTime}ms | Total: ${frameCount.get()} frames | Stalls: $stallCount")
            lastFpsTime = SystemClock.elapsedRealtime()
            windowFrameCount = 0
        }
    }

    /** Frames per second over the last completed one-second window. */
    fun getFps(): Int = lastFps

    /** Total frames recorded since [start]. */
    fun getFrameCount(): Long = frameCount.get()

    /**
     * A snapshot of the current statistics.
     *
     * Keys: `fps`, `frameCount`, `avgFrameTimeMs`, `minFrameTimeMs` and
     * `maxFrameTimeMs`.
     *
     * @return the statistics map; frame-time values are in milliseconds.
     */
    fun getStats(): Map<String, Any> = mapOf(
        "fps" to lastFps,
        "frameCount" to frameCount.get(),
        "avgFrameTimeMs" to if (frameTimeCount > 0) frameTimeSum / frameTimeCount else 0,
        "minFrameTimeMs" to if (frameTimeCount > 0) minFrameTime else 0,
        "maxFrameTimeMs" to maxFrameTime,
        "stalls" to stallCount
    )

    /**
     * Clears the accumulated frame-time statistics.
     *
     * The cumulative [getFrameCount] and the running flag are left untouched.
     */
    @Synchronized
    fun resetStats() {
        frameTimeSum = 0
        frameTimeCount = 0
        minFrameTime = Long.MAX_VALUE
        maxFrameTime = 0
    }

    private const val TAG = "LvglPerfMon"
}

