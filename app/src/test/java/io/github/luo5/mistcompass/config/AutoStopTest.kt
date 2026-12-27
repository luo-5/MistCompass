// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode
import org.junit.Assert.*
import org.junit.Test

class AutoStopTest {
    @org.junit.Test fun separateAppRouteAlsoExpires() {
        val policy = AppPolicyResolver.Policy(AppPolicyResolver.Kind.ROUTE)
        val c = ConfigManager.MockConfig(
            enabled = true, workMode = ConfigManager.WorkMode.LSPOSED,
            appPolicies = AppPolicyResolver.encode(mapOf("org.example.route" to policy)),
            stopAfterRoute = true, routeLoopMode = io.github.luo5.mistcompass.util.RouteLoopMode.ONCE,
            routeStartTimeMs = 1L, routeStartElapsedMs = 1L, routeSpeedMps = 100f
        )
        org.junit.Assert.assertTrue(AutoStop.expired(c, 1_000_000_000L, 1_000_000_000L))
        org.junit.Assert.assertFalse(AutoStop.expired(c.copy(appPolicies = ""), 1_000_000_000L, 1_000_000_000L))
    }

    private val start = MockConfig(enabled = true, stopMinutes = 1)
    private val armed = AutoStop.arm(start, MockConfig(), 500000, 2000)

    @Test fun monotonicDeadlineDespiteWallChanges() {
        assertEquals(560000L, armed.stopAtWall)
        assertEquals(62000L, armed.stopAtElapsed)
        assertFalse(AutoStop.expired(armed, Long.MAX_VALUE, 61999))
        assertTrue(AutoStop.expired(armed, 1, 62000))
        assertTrue(AutoStop.expired(armed, 1, 1999))
        assertFalse(AutoStop.expired(armed.copy(enabled = false), 1, 99999))
    }

    @Test fun enhancedUsesEarlierLimit() {
        val c = armed.copy(workMode = WorkMode.LSPOSED)
        assertFalse(AutoStop.expired(c, 559999, 61999))
        assertTrue(AutoStop.expired(c, 560000, 3000))
        assertTrue(AutoStop.expired(c, 300000, 62000))
        assertTrue(AutoStop.expired(c.copy(stopAtWall = 0), 0, 3000))
    }

    @Test fun editsNeverExtendTimerUnlessDurationChanged() {
        assertEquals(armed, AutoStop.arm(start, armed, 501000, 3000))
        assertEquals(903000L, AutoStop.arm(start.copy(stopMinutes = 15), armed, 501000, 3000).stopAtElapsed)
        val off = AutoStop.arm(armed.copy(stopMinutes = 0), armed, 501000, 3000)
        assertEquals(0L, off.stopAtElapsed)
        assertFalse(AutoStop.expired(off, Long.MAX_VALUE, Long.MAX_VALUE))
        // Once previous has already expired, saving a new enabled session must arm a fresh timer rather than copying stale deadline.
        val rearmed = AutoStop.arm(start, armed, 600000, 70000)
        assertEquals(660000L, rearmed.stopAtWall)
        assertEquals(130000L, rearmed.stopAtElapsed)
        assertFalse(AutoStop.expired(rearmed, 600000, 70000))
    }

    @Test fun invalidDurationOrOverflowRejected() {
        for (minutes in listOf(-1L, 1441L, Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) {
                AutoStop.arm(start.copy(stopMinutes = minutes), MockConfig(), 1, 1)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { AutoStop.arm(start, MockConfig(), Long.MAX_VALUE, 0) }
        assertEquals(1440L, ConfigManager.normalizeConfig(start.copy(stopMinutes = Long.MAX_VALUE)).stopMinutes)
        assertEquals(0L, ConfigManager.normalizeConfig(start.copy(stopMinutes = -1)).stopMinutes)
        assertTrue(AutoStop.expired(start, 5000, 0))
    }

    @Test fun onlyOneWayRouteStops() {
        val c = MockConfig(enabled = true, stopAfterRoute = true, routeEnabled = true,
            routeStartTimeMs = 5000, routeStartElapsedMs = 1000, routeLoopMode = RouteLoopMode.ONCE,
            routeStartWgsLat = 0.0, routeStartWgsLng = 0.0, routeEndWgsLat = 0.001,
            routeEndWgsLng = 0.0, routeSpeedMps = 1f)
        assertFalse(AutoStop.expired(c, 1, 112000))
        assertTrue(AutoStop.expired(c, 1, 113000))
        assertTrue(AutoStop.expired(c.copy(routeStartElapsedMs = 0), 117000, 1))
        assertTrue(AutoStop.expired(c.copy(routeEndWgsLat = 0.0), 5000, 1000))
        assertTrue(AutoStop.expired(c, 5000, 1))
        assertFalse(AutoStop.expired(c.copy(stopAfterRoute = false), 1, 113000))
        for (mode in listOf(RouteLoopMode.LOOP, RouteLoopMode.PING_PONG)) {
            assertFalse(AutoStop.expired(c.copy(routeLoopMode = mode), 1, 113000))
        }
    }
}
