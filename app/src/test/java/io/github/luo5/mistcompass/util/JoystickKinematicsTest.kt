// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.JoystickKinematics.Gear
import io.github.luo5.mistcompass.util.JoystickKinematics.Step
import io.github.luo5.mistcompass.util.JoystickKinematics.step
import org.junit.Assert.*
import org.junit.Test

class JoystickKinematicsTest {
    private val origin = LatLng(0.0, 0.0)

    private fun displacement(start: LatLng, end: LatLng) =
        CoordinateConverter.haversineDistanceMeters(start.lat, start.lng, end.lat, end.lng)

    @Test fun headingsFollowTheScreenVectorAndNormalizeDiagonals() {
        val directions = listOf(
            0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0, 1.0 to 1.0,
            0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0
        )
        directions.forEachIndexed { index, (dx, dy) ->
            val move = step(origin, dx, dy, Gear.JOG, 1000)
            assertEquals(45f * index, move.bearing, 0f)
            assertEquals(3f, move.speed, 0f)
            assertEquals(3.0, displacement(origin, move.point), 1e-6)
            val course = CoordinateConverter.initialBearingDegrees(0.0, 0.0, move.point.lat, move.point.lng)
            assertEquals(move.bearing, course, 0.001f)
        }
        assertTrue(step(origin, -1e-10, -1.0, Gear.WALK, 1000).bearing < 360f)
    }

    @Test fun allGearsScaleWithDeflectionAndElapsedTime() {
        val speeds = listOf(1.4f, 3f, 5.5f, 13.89f)
        for (gear in Gear.entries) {
            val full = step(origin, 1.0, 0.0, gear, 2000)
            assertEquals(speeds[gear.ordinal], full.speed, 0f)
            assertEquals(2.0 * full.speed, displacement(origin, full.point), 1e-6)
            val half = step(origin, 0.3, -0.4, gear, 250)
            assertEquals(full.speed / 2, half.speed, 1e-6f)
            assertEquals(0.25 * half.speed, displacement(origin, half.point), 1e-6)
            assertEquals(step(origin, 0.0, 1.0, gear, 5000), step(origin, 0.0, 1.0, gear, Long.MAX_VALUE))
        }
    }

    @Test fun crossingDateLineInEitherDirectionWrapsLongitude() {
        for (sign in listOf(-1.0, 1.0)) {
            val start = LatLng(0.0, sign * 179.999999)
            val move = step(start, sign, 0.0, Gear.BIKE, 1000)
            assertTrue(move.point.lng * sign < 0.0)
            assertTrue(move.point.lng >= -180.0 && move.point.lng < 180.0)
            assertEquals(5.5, displacement(start, move.point), 1e-6)
        }
    }

    @Test fun polesAndMeridianCrossingsStayOnTheSphere() {
        for (lat in listOf(90.0, 89.999999, -89.999999, -90.0)) {
            val start = LatLng(lat, 180.0)
            for ((dx, dy) in listOf(0.0 to 1.0, 0.0 to -1.0, 1.0 to 0.0, -1.0 to 0.0)) {
                val end = step(start, dx, dy, Gear.JOG, 1000).point
                assertTrue(CoordinateConverter.isValidCoordinate(end.lat, end.lng))
                assertEquals(3.0, displacement(start, end), 1e-6)
            }
        }
    }

    @Test fun idleAndMalformedInputsCannotGenerateMovementOrNonFiniteResults() {
        val start = LatLng(10.0, -30.0)
        val idle = Step(start, 0f, 0f)
        assertEquals(idle, step(start, 0.0, 0.0, Gear.WALK, 1000))
        for (dt in listOf(0L, -1L, Long.MIN_VALUE)) {
            assertEquals(idle, step(start, 0.0, -1.0, Gear.WALK, dt))
        }
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertEquals(idle, step(start, 1.0, value, Gear.BIKE, 1000))
            assertEquals(idle, step(start, value, -1.0, Gear.JOG, 1000))
        }
        for (bad in listOf(LatLng(91.0, 0.0), LatLng(0.0, -181.0), LatLng(Double.NaN, 1.0))) {
            assertEquals(Step(origin, 0f, 0f), step(bad, 1.0, 0.0, Gear.DRIVE, 1000))
        }
    }
}
