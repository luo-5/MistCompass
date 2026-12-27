// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.JoystickKinematics.Gear
import io.github.luo5.mistcompass.util.JoystickKinematics.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JoystickMotionTest {
    private val scheduled = mutableListOf<Long?>()
    private val writes = mutableListOf<Step?>()
    private val initial = Step(LatLng(0.0, 0.0), 0f, 0f)
    private val motion = JoystickMotion(initial, { scheduled += it }, { writes += it })

    @Test
    fun idleUsesOnlySlowPermissionChecksWithoutWritingCoordinates() {
        motion.start()
        repeat(10) { motion.tick((it + 1) * 2500L, 0.0, 0.0, Gear.WALK) }
        assertEquals(List(11) { 2500L }, scheduled)
        assertEquals(List(10) { null }, writes)
    }

    @Test
    fun firstFrameAfterLongIdleDoesNotIntegrateTimeSpentAtRest() {
        motion.start()
        motion.change(true, 60_000)
        motion.change(true, 60_001)
        assertEquals(listOf(2500L, 50L), scheduled)
        motion.tick(60_050, 1.0, 0.0, Gear.WALK)
        val moved = requireNotNull(writes.single())
        assertEquals(JoystickKinematics.step(initial.point, 1.0, 0.0, Gear.WALK, 50), moved)
    }

    @Test
    fun movementIsThrottledAndReleaseCancelsFramesAndWritesOneFinalStop() {
        motion.start()
        motion.change(true, 0)
        repeat(30) { motion.tick((it + 1) * 50L, 0.0, -1.0, Gear.DRIVE) }
        assertEquals(2, writes.size)
        assertTrue(writes.all { it != null && it.speed > 0f })
        motion.change(false, 1500)
        motion.change(false, 1501)
        assertEquals(2500L, scheduled.last())
        assertEquals(3, writes.size)
        assertEquals(0f, requireNotNull(writes.last()).speed, 0f)
        motion.close()
        assertEquals(3, writes.size)
        assertNull(scheduled.last())
    }

    @Test
    fun destructionWhileMovingStopsOnceAndRejectsLateCallbacks() {
        motion.start()
        motion.change(true, 10)
        motion.tick(60, 1.0, 0.0, Gear.JOG)
        motion.close()
        motion.close()
        motion.tick(110, 1.0, 0.0, Gear.JOG)
        motion.change(true, 115)
        assertEquals(listOf(2500L, 50L, 50L, null), scheduled)
        assertEquals(listOf(3f, 0f), writes.map { it?.speed })
        assertEquals(writes.first()?.point, writes.last()?.point)
    }
}
