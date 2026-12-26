// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode
import org.junit.Assert.*
import org.junit.Test

class RunScheduleTest {
    private val c = MockConfig(enabled = true, routeEnabled = true, routeSpeedMps = 2f,
        routeStartTimeMs = 10000, routeStartElapsedMs = 3000, routeLoopMode = RouteLoopMode.ONCE,
        routePath = "0.0,0.0\n0.0,0.001\n0.001,0.001")

    @Test fun noIdlePausedHiddenOrDuplicateServiceTicks() {
        assertEquals(1000L, RunSchedule.next(c, true, false, 10000, 3000))
        assertNull(RunSchedule.next(c, false, false, 10000, 3000))
        for (idle in listOf(c.copy(routeEnabled = false), c.copy(enabled = false), c.copy(routePaused = true),
                c.copy(routeStartTimeMs = 0), c.copy(routeOffsetMs = Playback.MAX_OFFSET))) {
            assertNull(RunSchedule.next(idle, true, false, 10000, 3000))
        }
        val timed = AutoStop.arm(c.copy(stopMinutes = 1), MockConfig(), 10000, 3000)
        assertNull(RunSchedule.next(timed, false, true, 10000, 3000))
        assertEquals(60000L, RunSchedule.next(timed, false, false, 10000, 3000))
        assertEquals(1L, RunSchedule.next(timed, true, false, 69999, 62999))
        assertEquals(0L, RunSchedule.next(timed, false, false, 70000, 63000))
    }

    @Test fun pausedSeekRateAndOneShotEndAgreeToTheMillisecond() {
        assertEquals(3, c.routeEngine.pointCount)
        val paused = Playback.change(c.copy(stopAfterRoute = true), 11000, 4000, paused = true, seek = 0.75)
        assertNull(RunSchedule.deadline(paused, 12000, 5000))
        val fast = Playback.change(paused, 12000, 5000, paused = false, rate = 4f)
        val delay = requireNotNull(RunSchedule.deadline(fast, 12000, 5000))
        assertTrue(delay in 6900..7000)
        assertFalse(AutoStop.expired(fast, 12000 + delay - 1, 5000 + delay - 1))
        assertTrue(AutoStop.expired(fast, 12000 + delay, 5000 + delay))
        assertEquals(0L, RunSchedule.deadline(Playback.change(fast, 12000, 5000, seek = 1.0), 12000, 5000))
        for (mode in listOf(RouteLoopMode.LOOP, RouteLoopMode.PING_PONG)) {
            assertNull(RunSchedule.deadline(fast.copy(routeLoopMode = mode), 12000, 5000))
        }
    }

    @Test fun clockRollbackCannotExtendDeadlinesAndRebootPreservesUntimedPlayback() {
        val timed = AutoStop.arm(c.copy(stopMinutes = 1), MockConfig(), 10000, 3000)
        val enhanced = timed.copy(workMode = WorkMode.LSPOSED)
        for (v in listOf(timed, enhanced)) {
            assertEquals(59000L, RunSchedule.deadline(v, Long.MIN_VALUE, 4000))
            assertEquals(0L, RunSchedule.deadline(v, 12000, 2999))
        }
        assertEquals(59000L, RunSchedule.deadline(timed, 70000, 4000))
        assertEquals(0L, RunSchedule.deadline(enhanced, 70000, 4000))
        assertEquals(0L, RunSchedule.deadline(c.copy(stopAfterRoute = true), 12000, 100))
        assertEquals(2.0, Playback.seconds(c, 12000, 100), 0.0)
        assertEquals(0.0, Playback.seconds(c, Long.MIN_VALUE, 100), 0.0)
        assertEquals(0.0, Playback.seconds(c.copy(routeStartTimeMs = 0), Long.MAX_VALUE, 100), 0.0)
    }
}
