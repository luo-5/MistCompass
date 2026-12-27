// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.config.ConfigManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MockLocationFactoryTest {
    @Test fun joystickMotionExpiresAndCannotOverrideAnAppPoint() {
        val raw = ConfigManager.MockConfig(enabled = true, workMode = ConfigManager.WorkMode.LSPOSED,
            joystickSpeed = 3f, joystickBearing = 270f, joystickElapsed = 1000L,
            appPolicies = "org.example.app|FIXED_POINT|1|2|1000")
        fun sample(time: Long, c: ConfigManager.MockConfig = raw) =
            MockLocationFactory.computeSample("gps", c, 0.0, nowElapsedMs = time)
        org.junit.Assert.assertEquals(3f, sample(1001).speedMps, 0f)
        org.junit.Assert.assertEquals(270f, sample(1001).bearingDegrees, 0f)
        for (clock in listOf(999L, 3501L)) org.junit.Assert.assertEquals(0f, sample(clock).speedMps, 0f)
        val fixed = io.github.luo5.mistcompass.config.AppPolicyResolver.effective(
            raw, "org.example.app", 10001, setOf("org.example.app")
        )!!
        org.junit.Assert.assertEquals(0f, sample(1001, fixed).speedMps, 0f)
        val invalid = ConfigManager.normalizeConfig(raw.copy(joystickSpeed = Float.NaN, joystickBearing = 360f))
        org.junit.Assert.assertEquals(0f, invalid.joystickSpeed, 0f)
        org.junit.Assert.assertEquals(0f, invalid.joystickBearing, 0f)
    }


    @Test
    fun computeSample_usesConfigAltitudeAndPreservesMockFlagByDefault() {
        val cfg = ConfigManager.MockConfig(
            enabled = true,
            altitudeMeters = 123.0,
            stripMockFlags = false,
            accuracyMinMeters = 4.0f,
            accuracyMaxMeters = 4.0f
        )
        val sample = MockLocationFactory.computeSample("gps", cfg, 0.0)
        assertTrue(sample.preserveMockFlag)
        assertEquals(123.0, sample.altitudeMeters, 0.35)
        assertEquals(4.0f, sample.accuracyMeters, 1e-5f)
        assertTrue(sample.satellites in 9..15)

        val stripped = MockLocationFactory.computeSample("network", cfg.copy(stripMockFlags = true), 0.0)
        assertFalse(stripped.preserveMockFlag)
        assertEquals(null, stripped.satellites)
    }

    @Test
    fun computeElapsedRouteSeconds_prefersMonotonicClockOverWallJump() {
        val cfg = ConfigManager.MockConfig(
            routeStartTimeMs = 1_700_000_000_000L,
            routeStartElapsedMs = 50_000L
        )
        // NTP jumped wall clock backwards by 10 minutes, monotonic clock advanced 12.5 seconds.
        val sec = MockLocationFactory.computeElapsedRouteSeconds(
            config = cfg,
            nowWallMs = 1_699_999_400_000L,
            nowElapsedMs = 62_500L
        )
        assertEquals(12.5, sec, 1e-9)

        // Device rebooted (elapsedRealtime reset < routeStartElapsedMs): fall back to wall clock.
        val afterReboot = MockLocationFactory.computeElapsedRouteSeconds(
            config = cfg,
            nowWallMs = 1_700_000_030_000L,
            nowElapsedMs = 1_000L
        )
        assertEquals(30.0, afterReboot, 1e-9)
    }

    @Test
    fun coarseCoordText_truncatesToTwoDecimals() {
        assertEquals("(39.91, 116.40)", MockLocationFactory.coarseCoordText(39.908823, 116.397470))
    }
}
