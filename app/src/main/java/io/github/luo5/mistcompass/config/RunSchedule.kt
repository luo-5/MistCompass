// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode
import kotlin.math.ceil

/** Null means no scheduled work. Changes to the saved snapshot invalidate the plan. */
internal object RunSchedule {
    fun deadline(c: MockConfig, wall: Long, elapsed: Long): Long? {
        if (!c.enabled) return null
        if (AutoStop.expired(c, wall, elapsed)) return 0L
        var delay = Long.MAX_VALUE
        if (c.stopMinutes > 0) {
            delay = c.stopAtElapsed - elapsed
            if (c.workMode == WorkMode.LSPOSED) delay = minOf(delay, c.stopAtWall - wall.coerceAtLeast(0L))
        }
        if (c.stopAfterRoute && c.usesRoute() && c.routeLoopMode == RouteLoopMode.ONCE && !c.routePaused) {
            val left = c.routeEngine.durationSeconds(c.routeSpeedMps) - Playback.seconds(c, wall, elapsed)
            delay = minOf(delay, ceil(left * 1000 / Playback.rate(c.routeRate)).toLong())
        }
        return delay.takeUnless { it == Long.MAX_VALUE }?.coerceAtLeast(1L)
    }

    fun preview(c: MockConfig, visible: Boolean, wall: Long, elapsed: Long): Boolean {
        if (!visible || !c.enabled || !c.usesRoute() || c.routePaused || !c.hasValidRoute()) return false
        val duration = c.routeEngine.durationSeconds(c.routeSpeedMps)
        return duration > 0 && (c.routeLoopMode != RouteLoopMode.ONCE || Playback.seconds(c, wall, elapsed) < duration)
    }

    fun next(c: MockConfig, visible: Boolean, serviceOwnsExpiry: Boolean, wall: Long, elapsed: Long): Long? {
        val deadline = if (serviceOwnsExpiry) null else deadline(c, wall, elapsed)
        if (!preview(c, visible, wall, elapsed)) return deadline
        return minOf(deadline ?: Long.MAX_VALUE, 1000L)
    }
}
