// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android

import com.lvgl.android.input.GestureFrame
import com.lvgl.android.input.GestureRecognizer
import com.lvgl.android.input.Gestures
import com.lvgl.android.input.LvglInputProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests that don't depend on Android framework mocked classes.
 */
class GestureLogicTest {

    @Test
    fun testGestureConfig() {
        val config = GestureRecognizer.Config()
        assertEquals(100f, config.minSwipeDistance, 0f)
        assertEquals(500L, config.longPressTimeout)
        assertEquals(15f, config.rotationThreshold, 0f)
    }

    @Test
    fun customConfigIsApplied() {
        val custom = GestureRecognizer(
            GestureRecognizer.Config(
                minSwipeDistance = 50f,
                minSwipeVelocity = 0f,
                longPressTimeout = 300L
            )
        )
        assertNull(custom.handle(down(10f, 10f, 0L)))
        custom.handle(up(70f, 10f, 100L))
        assertTrue(
            "a 60 px swipe must be recognised with minSwipeDistance = 50",
            custom.consumeLastGesture() is Gestures.Swipe
        )

        /* The same movement is below the default 100 px threshold. */
        val defaults = GestureRecognizer()
        assertNull(defaults.handle(down(10f, 10f, 0L)))
        defaults.handle(up(70f, 10f, 100L))
        assertNull(defaults.consumeLastGesture())
    }

    @Test
    fun testGesturesSealed() {
        val tap = Gestures.Tap(10f, 20f)
        assertEquals(10f, tap.x, 0f)
        assertEquals(20f, tap.y, 0f)

        val swipe = Gestures.Swipe(Gestures.Direction.UP, 100f, -200f)
        assertEquals(Gestures.Direction.UP, swipe.direction)

        val pinch = Gestures.Pinch(1.5f, 50f, 50f)
        assertEquals(1.5f, pinch.scaleFactor, 0f)

        val rotate = Gestures.Rotate(90f, 50f, 50f)
        assertEquals(90f, rotate.rotation, 0f)
        assertEquals(50f, rotate.centerX, 0f)
    }

    private fun down(x: Float, y: Float, at: Long = 0L) = GestureFrame(
        action = 0, x = x, y = y, pointerCount = 1, eventTime = at,
        pointer0X = x, pointer0Y = y
    )

    private fun up(x: Float, y: Float, at: Long) = GestureFrame(
        action = 1, x = x, y = y, pointerCount = 1, eventTime = at,
        pointer0X = x, pointer0Y = y
    )

    @Test
    fun tapIsReturnedDirectly() {
        val recognizer = GestureRecognizer()
        assertNull(recognizer.handle(down(20f, 30f)))
        val result = recognizer.handle(up(21f, 31f, 50L))
        assertTrue(result is Gestures.Tap)
        assertEquals(21f, (result as Gestures.Tap).x, 0f)
        /* A direct result is never also queued for consumeLastGesture(). */
        assertNull(recognizer.consumeLastGesture())
    }

    @Test
    fun longPressIsReturnedDirectly() {
        val recognizer = GestureRecognizer()
        assertNull(recognizer.handle(down(20f, 30f, 0L)))
        val result = recognizer.handle(up(22f, 31f, 600L))
        assertTrue(result is Gestures.LongPress)
        assertEquals(600L, (result as Gestures.LongPress).duration)
        assertNull(recognizer.consumeLastGesture())
    }

    @Test
    fun swipeIsQueuedAndDeliveredOnce() {
        val recognizer = GestureRecognizer()
        assertNull(recognizer.handle(down(10f, 10f, 0L)))
        assertNull(recognizer.handle(up(260f, 10f, 100L)))
        val queued = recognizer.consumeLastGesture()
        assertTrue(queued is Gestures.Swipe)
        assertEquals(Gestures.Direction.RIGHT, (queued as Gestures.Swipe).direction)
        assertNull(recognizer.consumeLastGesture())
    }

    @Test
    fun pinchIsQueuedWithoutSpuriousTap() {
        val recognizer = GestureRecognizer()
        assertNull(recognizer.handle(down(100f, 100f, 0L)))
        assertNull(
            recognizer.handle(
                GestureFrame(
                    action = 5, x = 0f, y = 0f, pointerCount = 2, eventTime = 20L,
                    pointer0X = 50f, pointer0Y = 100f,
                    pointer1X = 150f, pointer1Y = 100f
                )
            )
        )
        assertNull(
            recognizer.handle(
                GestureFrame(
                    action = 2, x = 100f, y = 100f, pointerCount = 2, eventTime = 40L,
                    pointer0X = 0f, pointer0Y = 100f,
                    pointer1X = 200f, pointer1Y = 100f
                )
            )
        )
        val queued = recognizer.consumeLastGesture()
        assertTrue(queued is Gestures.Pinch)
        assertEquals(2f, (queued as Gestures.Pinch).scaleFactor, 0f)
        /* The final UP must not produce a tap as well. */
        assertNull(recognizer.handle(up(100f, 100f, 60L)))
        assertNull(recognizer.consumeLastGesture())
    }

    @Test
    fun rotateIsDetectedFromTwoPointerAngleDelta() {
        val recognizer = GestureRecognizer()
        assertNull(recognizer.handle(down(100f, 100f, 0L)))
        /* Initial pointer line: (50,100) -> (150,100) is 0 degrees. */
        assertNull(
            recognizer.handle(
                GestureFrame(
                    action = 5, x = 0f, y = 0f, pointerCount = 2, eventTime = 20L,
                    pointer0X = 50f, pointer0Y = 100f,
                    pointer1X = 150f, pointer1Y = 100f
                )
            )
        )
        /* Rotated to (100,50) -> (100,150): 90 degrees clockwise in screen coords. */
        assertNull(
            recognizer.handle(
                GestureFrame(
                    action = 2, x = 100f, y = 100f, pointerCount = 2, eventTime = 40L,
                    pointer0X = 100f, pointer0Y = 50f,
                    pointer1X = 100f, pointer1Y = 150f
                )
            )
        )
        val queued = recognizer.consumeLastGesture()
        assertTrue(queued is Gestures.Rotate)
        assertEquals(90f, (queued as Gestures.Rotate).rotation, 0f)
        assertEquals(100f, queued.centerX, 0f)
        assertEquals(100f, queued.centerY, 0f)
        assertNull(recognizer.handle(up(100f, 100f, 60L)))
    }

    @Test
    fun processorForwardsDirectTapResult() {
        /* The processor keeps only an unused Context reference; null is safe
         * here and avoids needing an Android runtime in a plain JVM test. */
        val processor = LvglInputProcessor(null)
        assertNull(processor.process(down(5f, 6f, 0L)))
        val tap = processor.process(up(5f, 6f, 50L))
        assertTrue(tap is Gestures.Tap)
    }
}
