// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigManagerTest {

    @Test
    fun defaultConfig_hasSafeDefaults() {
        val defaults = ConfigManager.MockConfig()
        assertEquals(ConfigManager.WorkMode.STANDALONE, defaults.workMode)
        assertFalse(defaults.enabled)
        assertFalse(defaults.globalMode)
        assertFalse(defaults.stripMockFlags)
        assertTrue(defaults.targetPackages.isEmpty())
        assertTrue(defaults.isCoordinateReady())
        assertFalse(defaults.isRouteReady())
    }

    @Test
    fun normalizeConfig_filtersRestrictedPackagesAndClampsBounds() {
        val raw = ConfigManager.MockConfig(
            enabled = true,
            coordSystem = ConfigManager.CoordSystem.WGS84,
            inputLat = 39.900000,
            inputLng = 116.400000,
            accuracyMinMeters = -5.0f,
            accuracyMaxMeters = 999.0f,
            jitterMeters = 350.0,
            routeSpeedMps = 500.0f,
            targetPackages = setOf(
                "com.example.app",
                "com.alibaba.android.rimet",
                "com.eg.android.AlipayGphone"
            )
        )
        val normalized = ConfigManager.normalizeConfig(raw)
        assertEquals(setOf("com.example.app"), normalized.targetPackages)
        assertEquals(1.0f, normalized.accuracyMinMeters, 1e-6f)
        assertEquals(500.0f, normalized.accuracyMaxMeters, 1e-6f)
        assertEquals(200.0, normalized.jitterMeters, 1e-6)
        assertEquals(100.0f, normalized.routeSpeedMps, 1e-6f)
        assertEquals(39.900000, normalized.wgs84Lat, 1e-9)
        assertEquals(116.400000, normalized.wgs84Lng, 1e-9)
    }

    @Test
    fun parseTargetPackages_splitsMixedDelimitersAndDeduplicates() {
        val parsed = ConfigManager.parseTargetPackages(
            " com.foo.a, com.foo.b;\ncom.foo.c\tcom.foo.a  \r\n "
        )
        assertEquals(setOf("com.foo.a", "com.foo.b", "com.foo.c"), parsed)
        assertTrue(ConfigManager.parseTargetPackages(" , ; \n ").isEmpty())
    }

    @Test
    fun isRouteReady_requiresEnabledTimestampAndValidCoords() {
        val valid = ConfigManager.MockConfig(
            routeEnabled = true,
            routeStartTimeMs = 1_700_000_000_000L
        )
        assertTrue(valid.isRouteReady())
        assertFalse(valid.copy(routeEnabled = false).isRouteReady())
        assertFalse(valid.copy(routeStartTimeMs = 0L).isRouteReady())
        assertFalse(valid.copy(routeEndWgsLat = Double.NaN).isRouteReady())
    }
}
