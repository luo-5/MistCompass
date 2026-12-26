// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.*
import org.junit.Test

class PolylineRouteEngineTest {
    private val a = LatLng(0.0, 0.0)
    private val b = LatLng(0.0, 0.001)
    private val c = LatLng(0.002, 0.001)
    private val route = PolylineRouteEngine(listOf(a, b, b, c))

    @Test fun distanceWeightedInterpolationAndSmoothTurn() {
        val duration = route.durationSeconds(2f)
        assertEquals(333.585, route.distanceMeters, 0.01)
        assertEquals(route.distanceMeters / 2, duration, 1e-10)
        val corner = route.sample(2f, duration / 3, RouteLoopMode.ONCE)
        assertEquals(b.lng, corner.lng, 1e-9)
        assertEquals(45f, corner.bearingDegrees, 0.01f)
        val north = route.sample(2f, duration * 2 / 3, RouteLoopMode.ONCE)
        assertEquals(0.001, north.lat, 1e-9)
        assertEquals(0f, north.bearingDegrees, 0.001f)
    }

    @Test fun loopAndReverseFollowDistance() {
        val time = route.durationSeconds(4f) * 1.25
        val once = route.sample(4f, time, RouteLoopMode.ONCE)
        assertEquals(0f, once.speedMps, 0f)
        assertEquals(c.lat, once.lat, 1e-9)
        val loop = route.sample(4f, time, RouteLoopMode.LOOP)
        assertEquals(0.25, loop.progressFraction, 1e-9)
        assertEquals(90f, loop.bearingDegrees, 0.01f)
        val reverse = route.sample(4f, time, RouteLoopMode.PING_PONG)
        assertEquals(0.75, reverse.progressFraction, 1e-9)
        assertEquals(180f, reverse.bearingDegrees, 0.01f)
    }

    @Test fun degeneratePointsAndInvalidTime() {
        val same = PolylineRouteEngine(listOf(a, a, a))
        assertEquals(0f, same.sample(2f, 10.0, RouteLoopMode.LOOP).speedMps, 0f)
        assertEquals(0.0, route.durationSeconds(Float.NaN), 0.0)
        for (t in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.MAX_VALUE)) {
            assertEquals(0.0, route.sample(2f, t, RouteLoopMode.LOOP).progressFraction, 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) { PolylineRouteEngine(listOf(a)) }
    }

    @Test fun legacyTwoPointCompatibilityAndDateLine() {
        val p = LatLng(0.0, 179.0)
        val q = LatLng(0.0, -179.0)
        val two = PolylineRouteEngine(listOf(p, q))
        for (mode in RouteLoopMode.values()) {
            val t = two.durationSeconds(2f) * 1.3
            assertEquals(CoordinateConverter.interpolateRoutePosition(p.lat, p.lng, q.lat, q.lng, 2f, t, mode),
                two.sample(2f, t, mode))
        }
        val crossing = PolylineRouteEngine(listOf(p, q, q))
        val mid = crossing.sample(2f, crossing.durationSeconds(2f) / 2, RouteLoopMode.ONCE)
        assertEquals(180.0, kotlin.math.abs(mid.lng), 1e-9)
        assertEquals(90f, mid.bearingDegrees, 0.01f)
    }

    @Test fun encodingIsBoundedAndInvalidRecordsAreRejected() {
        val points = List(2000) { if (it % 2 == 0) a else b }
        val encoded = PolylineRouteEngine.encode(points)
        assertEquals(points, PolylineRouteEngine.decode(encoded))
        for (bad in listOf("", "0,0", "0,0\n1,2,3", "0,0\nInfinity,2", "0,0\nNaN,2",
            "0,0\n-91,0", "0,0\n0,181", "$encoded\n0,0")) {
            assertTrue(PolylineRouteEngine.decode(bad).isEmpty())
        }
    }
}
