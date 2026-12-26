// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.RouteLoopMode

object AutoStop {
    const val MAX_MINUTES = 1440L

    fun arm(c: MockConfig, previous: MockConfig, wall: Long, elapsed: Long): MockConfig {
        if (!c.enabled || c.stopMinutes == 0L) return c.copy(stopAtWall = 0, stopAtElapsed = 0)
        require(c.stopMinutes in 1..MAX_MINUTES)
        val duration = c.stopMinutes * 60_000L
        require(wall in 1..Long.MAX_VALUE - duration && elapsed in 0..Long.MAX_VALUE - duration)
        // Saving an unrelated edit must not extend an active session.
        if (previous.enabled && previous.stopMinutes == c.stopMinutes) {
            return c.copy(stopAtWall = previous.stopAtWall, stopAtElapsed = previous.stopAtElapsed)
        }
        return c.copy(stopAtWall = wall + duration, stopAtElapsed = elapsed + duration)
    }

    fun expired(c: MockConfig, wall: Long, elapsed: Long): Boolean {
        if (!c.enabled) return false
        if (c.stopMinutes != 0L) {
            if (c.stopMinutes !in 1..MAX_MINUTES) return true
            val duration = c.stopMinutes * 60_000L
            // A reset elapsed clock (reboot) must never extend a timed run.
            if (c.stopAtWall <= duration || c.stopAtElapsed < duration ||
                elapsed < c.stopAtElapsed - duration || elapsed >= c.stopAtElapsed
            ) return true
            if (c.workMode == WorkMode.LSPOSED && wall >= c.stopAtWall) return true
        }
        if (!c.stopAfterRoute || !c.routeEnabled || c.routeLoopMode != RouteLoopMode.ONCE) return false
        if (!c.isRouteReady() || !c.routeSpeedMps.isFinite() || c.routeSpeedMps <= 0) return true
        val distance = CoordinateConverter.haversineDistanceMeters(
            c.routeStartWgsLat, c.routeStartWgsLng, c.routeEndWgsLat, c.routeEndWgsLng
        )
        val age = if (c.routeStartElapsedMs > 0) {
            if (elapsed < c.routeStartElapsedMs) return true
            elapsed - c.routeStartElapsedMs
        } else {
            if (wall < c.routeStartTimeMs) return true
            wall - c.routeStartTimeMs
        }
        return distance < 0.05 || age / 1000.0 * c.routeSpeedMps >= distance
    }
}
