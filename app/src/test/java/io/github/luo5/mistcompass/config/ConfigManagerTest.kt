// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.SharedPreferences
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

    @Test
    fun normalizeConfig_replacesNonFiniteNumbersAndCapsPackages() {
        val many = (1..250).map { "com.example.p$it" } + listOf("invalid", "123.bad", "no_dot")
        val raw = ConfigManager.MockConfig(
            inputLat = Double.NaN,
            inputLng = Double.POSITIVE_INFINITY,
            routeStartInputLat = Double.NaN,
            routeEndInputLng = Double.NEGATIVE_INFINITY,
            accuracyMinMeters = Float.NaN,
            accuracyMaxMeters = Float.POSITIVE_INFINITY,
            jitterMeters = Double.NaN,
            altitudeMeters = Double.NaN,
            routeSpeedMps = Float.NaN,
            routeStartTimeMs = -10L,
            routeStartElapsedMs = -5L,
            targetPackages = many.toSet()
        )
        val n = ConfigManager.normalizeConfig(raw)
        assertTrue(n.inputLat.isFinite() && n.inputLng.isFinite())
        assertTrue(n.routeStartInputLat.isFinite() && n.routeEndInputLng.isFinite())
        assertTrue(n.accuracyMinMeters.isFinite() && n.accuracyMaxMeters.isFinite())
        assertTrue(n.jitterMeters.isFinite() && n.altitudeMeters.isFinite() && n.routeSpeedMps.isFinite())
        assertEquals(0L, n.routeStartTimeMs)
        assertEquals(0L, n.routeStartElapsedMs)
        assertEquals(200, n.targetPackages.size)
        assertFalse(n.targetPackages.contains("invalid"))
        assertFalse(n.targetPackages.contains("no_dot"))
    }

    @Test
    fun readFromSharedPreferences_toleratesWrongValueTypes() {
        val fake = object : SharedPreferences {
            private val data = mapOf<String, Any?>(
                "enabled" to "not-a-bool",
                "accuracy_min" to "bad-float",
                "route_start_time_ms" to "bad-long",
                "input_lat" to 12345,
                "input_lng" to "999.0"
            )
            override fun getAll(): MutableMap<String, *> = data.toMutableMap()
            override fun getString(key: String?, defValue: String?): String? =
                when (val v = data[key]) {
                    null -> defValue
                    is String -> v
                    else -> throw ClassCastException("wrong type")
                }
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
            override fun getInt(key: String?, defValue: Int): Int = defValue
            override fun getLong(key: String?, defValue: Long): Long =
                if (data[key] is Long) data[key] as Long else if (data.containsKey(key)) throw ClassCastException() else defValue
            override fun getFloat(key: String?, defValue: Float): Float =
                if (data[key] is Float) data[key] as Float else if (data.containsKey(key)) throw ClassCastException() else defValue
            override fun getBoolean(key: String?, defValue: Boolean): Boolean =
                if (data[key] is Boolean) data[key] as Boolean else if (data.containsKey(key)) throw ClassCastException() else defValue
            override fun contains(key: String?): Boolean = data.containsKey(key)
            override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
        val cfg = ConfigManager.readFromSharedPreferences(fake)
        assertFalse(cfg.enabled)
        assertEquals(5.0f, cfg.accuracyMinMeters, 1e-6f)
        assertEquals(0L, cfg.routeStartTimeMs)
        assertEquals(ConfigManager.DEFAULT_INPUT_LAT, cfg.inputLat, 1e-9)
        assertEquals(ConfigManager.DEFAULT_INPUT_LNG, cfg.inputLng, 1e-9)
    }
}
