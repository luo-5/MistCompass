// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode

object AutoStop {
    const val MAX_MINUTES = 1440L

    fun arm(c: MockConfig, previous: MockConfig, wall: Long, elapsed: Long): MockConfig {
        if (!c.enabled || c.stopMinutes == 0L) return c.copy(stopAtWall = 0, stopAtElapsed = 0)
        require(c.stopMinutes in 1..MAX_MINUTES)
        val duration = c.stopMinutes * 60_000L
        require(wall in 1..Long.MAX_VALUE - duration && elapsed in 0..Long.MAX_VALUE - duration)
        // Saving an unrelated edit must not extend an active (non-expired) session.
        if (previous.enabled && previous.stopMinutes == c.stopMinutes && !expired(previous, wall, elapsed)) {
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
        if (!c.stopAfterRoute || !c.usesRoute() || c.routeLoopMode != RouteLoopMode.ONCE) return false
        // If only a per-app ROUTE policy exists without an initialized global route, let that policy fail-closed
        // without aborting unrelated FIXED_POINT / FUZZY_PRIVACY apps.
        if (!c.routeEnabled && !c.hasValidRoute()) return false
        if (!c.hasValidRoute() || !c.routeSpeedMps.isFinite() || c.routeSpeedMps <= 0) return true
        if (c.routeStartElapsedMs > 0 && elapsed < c.routeStartElapsedMs) return true
        if (c.routeStartElapsedMs == 0L && wall < c.routeStartTimeMs) return true
        return c.routeEngine.distanceMeters < 0.05 ||
            Playback.seconds(c, wall, elapsed) >= c.routeEngine.durationSeconds(c.routeSpeedMps)
    }
}
