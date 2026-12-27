// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.util.RouteLoopMode
import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val c = ConfigManager.MockConfig(enabled = true, routeEnabled = true, routeStartTimeMs = 1000,
        routeStartElapsedMs = 1000, routePath = "0,0\n0,0.01\n0,0", routeSpeedMps = 10f,
        routeLoopMode = RouteLoopMode.ONCE, stopAfterRoute = true)

    @Test fun pauseRateSeek() {
        val paused = Playback.change(c, 2000, 2000, paused = true)
        assertEquals(1.0, Playback.seconds(paused, 9000, 9000), 0.001)
        val fast = Playback.change(paused, 9000, 9000, paused = false, rate = 4f)
        assertEquals(5.0, Playback.seconds(fast, 10000, 10000), 0.001)
        val end = Playback.change(fast, 10000, 10000, seek = 1.0)
        assertTrue(AutoStop.expired(end, 10000, 10000))
        assertFalse(AutoStop.expired(fast, 10000, 10000))
    }

    @Test fun sanitize() {
        val config = ConfigManager.normalizeConfig(c.copy(routeRate = Float.NaN, routePath = "NaN,1", routeOffsetMs = -1))
        assertEquals(1f, config.routeRate, 0f)
        assertTrue(config.routePath.isEmpty())
        assertEquals(0L, config.routeOffsetMs)
    }
}
