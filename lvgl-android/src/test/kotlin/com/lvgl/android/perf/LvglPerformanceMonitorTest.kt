// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The monitor is the only source of the measured numbers in
 * `docs/performance.md`, so its contract is asserted, not described:
 *
 * - the first frame after [LvglPerformanceMonitor.start] is a warm-up that only
 *   seeds the clock (it used to span the screen build and inflate every row),
 * - frames are counted once each and the interval is the real delta,
 * - `start()` resets every statistic,
 * - a UI-thread start/stop racing the render-thread sink neither throws nor
 *   produces a negative frame time.
 *
 * Runs on Robolectric so `SystemClock` can be advanced deterministically; the
 * production code has no injectable clock on purpose (the sink is called once
 * per rendered frame and a parameter would be paid on every frame).
 */
@RunWith(RobolectricTestRunner::class)
class LvglPerformanceMonitorTest {

    @Before
    fun reset() {
        LvglPerformanceMonitor.stop()
        LvglPerformanceMonitor.resetStats()
    }

    private fun advanceMs(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    }

    /** A statistic as a Long, because the map mixes Int and Long values. */
    private fun stat(name: String): Long =
        (LvglPerformanceMonitor.getStats()[name] as Number).toLong()

    /** The warm-up frame plus [frames] steady 16.67 ms frames. */
    private fun tick(frames: Int, intervalMs: Long = 16) {
        LvglPerformanceMonitor.onFrameRendered()   // warm-up
        repeat(frames) {
            advanceMs(intervalMs)
            LvglPerformanceMonitor.onFrameRendered()
        }
    }

    @Test
    fun warmUpFrameSeedsTheClockAndIsNotCounted() {
        LvglPerformanceMonitor.start()
        /* A real start() runs before the first surface frame exists, so the gap
         * to the first frame is the screen build (seconds). */
        advanceMs(5_000)
        LvglPerformanceMonitor.onFrameRendered()

        assertEquals("warm-up must not count a frame", 0L, LvglPerformanceMonitor.getFrameCount())
        assertEquals(0L, stat("minFrameTimeMs"))
        assertEquals(0L, stat("maxFrameTimeMs"))

        advanceMs(16)
        LvglPerformanceMonitor.onFrameRendered()
        assertEquals(1L, LvglPerformanceMonitor.getFrameCount())
        assertEquals("the first counted frame spans exactly one interval", 16L, stat("avgFrameTimeMs"))
    }

    @Test
    fun countsFramesAndAveragesTheInterval() {
        LvglPerformanceMonitor.start()
        tick(10)

        assertEquals(10L, LvglPerformanceMonitor.getFrameCount())
        assertEquals(16L, stat("avgFrameTimeMs"))
        assertEquals(16L, stat("minFrameTimeMs"))
        assertEquals(16L, stat("maxFrameTimeMs"))
    }

    @Test
    fun startResetsEveryStatistic() {
        LvglPerformanceMonitor.start()
        tick(5)
        assertEquals(5L, LvglPerformanceMonitor.getFrameCount())

        LvglPerformanceMonitor.start()
        assertEquals(0L, LvglPerformanceMonitor.getFrameCount())
        assertEquals(0L, stat("maxFrameTimeMs"))
    }

    @Test
    fun aMultiSecondGapIsAStallNotAFrameInterval() {
        LvglPerformanceMonitor.start()
        tick(2)
        assertEquals(0L, stat("stalls"))

        /* A screen build / GC pause / doze between two frames. */
        advanceMs(5_000)
        LvglPerformanceMonitor.onFrameRendered()

        assertEquals("the gap must be reported as a stall", 1L, stat("stalls"))
        assertEquals("the frame itself still counts", 3L, LvglPerformanceMonitor.getFrameCount())
        assertEquals("the stall must not enter the max frame time", 16L, stat("maxFrameTimeMs"))
        assertEquals("the stall must not enter the average", 16L, stat("avgFrameTimeMs"))
    }

    @Test
    fun stopStopsCounting() {
        LvglPerformanceMonitor.start()
        tick(3)
        val counted = LvglPerformanceMonitor.getFrameCount()

        LvglPerformanceMonitor.stop()
        tick(5)
        assertEquals(counted, LvglPerformanceMonitor.getFrameCount())
    }

    /**
     * The documented contract allows [LvglPerformanceMonitor.start] from the UI
     * thread while the sink runs on the render thread. This is the shape that
     * was racy before the state became volatile.
     */
    @Test
    fun concurrentStartStopWithFramesStaysConsistent() {
        val stop = AtomicBoolean(false)
        val started = CountDownLatch(1)
        val renderThread = Thread {
            started.countDown()
            var i = 0
            while (!stop.get()) {
                if (i++ % 7 == 0) advanceMs(16)
                LvglPerformanceMonitor.onFrameRendered()
            }
        }
        renderThread.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))

        repeat(50) {
            LvglPerformanceMonitor.start()
            Thread.yield()
            LvglPerformanceMonitor.resetStats()
            Thread.yield()
            LvglPerformanceMonitor.stop()
            Thread.yield()
        }
        stop.set(true)
        renderThread.join(2_000)

        assertTrue("min frame time must never be negative", stat("minFrameTimeMs") >= 0)
        assertTrue("max frame time must never be negative", stat("maxFrameTimeMs") >= 0)
        assertTrue("frame count must never be negative", LvglPerformanceMonitor.getFrameCount() >= 0)
    }
}
