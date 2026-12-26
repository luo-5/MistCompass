// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.JoystickKinematics.Gear
import io.github.luo5.mistcompass.util.JoystickKinematics.Step

/** Exactly one pending callback. Idle callbacks only recheck the active configuration. */
internal class JoystickMotion(
    private var position: Step,
    private val schedule: (Long?) -> Unit,
    private val sync: (Step?) -> Unit
) {
    private var moving = false
    private var closed = false
    private var lastStep = 0L
    private var lastWrite = -WRITE_MS

    fun start() {
        if (closed) return
        settle()
        schedule(IDLE_MS)
    }

    fun change(active: Boolean, now: Long) {
        if (closed || active == moving) return
        moving = active
        lastStep = now
        if (!active) settle()
        schedule(if (active) STEP_MS else IDLE_MS)
    }

    fun tick(now: Long, dx: Double, dy: Double, gear: Gear) {
        if (closed) return
        if (!moving) {
            sync(null)
            schedule(IDLE_MS)
            return
        }
        position = JoystickKinematics.step(position.point, dx, dy, gear, now - lastStep)
        lastStep = now
        if (now - lastWrite >= WRITE_MS) {
            sync(position)
            lastWrite = now
        }
        schedule(STEP_MS)
    }

    fun close() {
        if (closed) return
        closed = true
        schedule(null)
        settle()
    }

    private fun settle() {
        if (position.speed == 0f) return
        position = position.copy(speed = 0f)
        sync(position)
    }

    companion object {
        private const val STEP_MS = 50L
        private const val IDLE_MS = 2500L
        private const val WRITE_MS = 1000L
    }
}
