// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.PolylineRouteEngine

object Playback {
    const val MAX_OFFSET = 201_000_000_000_000L
    val rates = listOf(0.5f, 1f, 2f, 4f)
    fun rate(value: Float) = value.takeIf { it in rates } ?: 1f
    fun clean(path: String) = if (path.isEmpty() || path.length > 120000) "" else
        path.takeIf { PolylineRouteEngine.decode(it).size in 2..2000 }.orEmpty()

    fun seconds(c: MockConfig, wall: Long, elapsed: Long): Double {
        val age = when {
            c.routePaused || c.routeStartTimeMs <= 0L -> 0L
            c.routeStartElapsedMs > 0 && elapsed >= c.routeStartElapsedMs -> elapsed - c.routeStartElapsedMs
            else -> if (wall >= c.routeStartTimeMs) wall - c.routeStartTimeMs else 0L
        }
        return (c.routeOffsetMs.coerceIn(0, MAX_OFFSET) + age.toDouble() * rate(c.routeRate)) / 1000
    }

    fun change(c: MockConfig, wall: Long, elapsed: Long, paused: Boolean = c.routePaused,
               rate: Float = c.routeRate, seek: Double? = null): MockConfig {
        val offset = if (seek != null && seek.isFinite()) {
            c.routeEngine.durationSeconds(c.routeSpeedMps) * seek.coerceIn(0.0, 1.0)
        } else if (c.routeStartTimeMs > 0) seconds(c, wall, elapsed) else 0.0
        return c.copy(routeStartTimeMs = wall, routeStartElapsedMs = elapsed, routePaused = paused,
            routeRate = rate(rate), routeOffsetMs = kotlin.math.ceil(offset * 1000).toLong().coerceIn(0, MAX_OFFSET))
    }
}
