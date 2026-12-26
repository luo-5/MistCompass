// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import org.junit.Assert.*
import org.junit.Test

class AppPolicyResolverTest {
    private val name = "org.example.app"
    private val other = "org.example.other"
    private val global = ConfigManager.MockConfig(enabled = true, workMode = WorkMode.LSPOSED, globalMode = true)
    private val fixed = Policy(Kind.FIXED_POINT, 1.0, -2.0)
    private val fuzzy = Policy(Kind.FUZZY_PRIVACY, radius = 3000L)
    private val pass = Policy(Kind.PASSTHROUGH)
    private val route = Policy(Kind.ROUTE)

    private fun config(vararg entries: Pair<String, Policy>) =
        global.copy(appPolicies = AppPolicyResolver.encode(mapOf(*entries)))

    @Test fun hardExclusionsOverrideEveryStrategyAcrossUsers() {
        assertEquals(20, RestrictedPackages.ALL.size)
        for (restrictedName in RestrictedPackages.ALL + ConfigManager.MODULE_PACKAGE_NAME) {
            for (policy in listOf(fixed, fuzzy, route, pass)) {
                val cfg = config(name to policy, restrictedName to policy).copy(routeStartTimeMs = 1L)
                assertFalse(restrictedName in AppPolicyResolver.decode(cfg.appPolicies))
                val shared = setOf(name, restrictedName)
                for (pkg in listOf(restrictedName, name, null)) {
                    assertEquals(pass, AppPolicyResolver.resolve(cfg, pkg, 110000, shared))
                    assertNull(AppPolicyResolver.effective(cfg, pkg, 110000, shared))
                }
            }
        }
    }

    @Test fun coreUnknownMismatchInactiveAndStandaloneAreExcluded() {
        val cfg = config(name to fixed)
        for (uid in listOf(null, -1, 0, 9999, 109999)) {
            assertNull(AppPolicyResolver.effective(cfg, name, uid, setOf(name)))
        }
        for (packages in listOf(emptySet(), setOf(other), setOf(name, "invalid"))) {
            assertNull(AppPolicyResolver.effective(cfg, name, 10000, packages))
        }
        assertNull(AppPolicyResolver.effective(cfg.copy(enabled = false), name, 10000, setOf(name)))
        assertNull(AppPolicyResolver.effective(cfg.copy(workMode = WorkMode.STANDALONE), name, 10000, setOf(name)))
    }

    @Test fun sharedUidPassTakesPrecedenceAndAmbiguityFailsClosed() {
        val shared = setOf(name, other)
        val mixed = config(name to fixed, other to fuzzy)
        assertEquals(pass, AppPolicyResolver.resolve(mixed, null, 10000, shared))
        assertEquals(fixed, AppPolicyResolver.resolve(mixed, name, 10000, shared))
        assertEquals(fuzzy, AppPolicyResolver.resolve(mixed, other, 10000, shared))
        assertEquals(pass, AppPolicyResolver.resolve(config(name to fixed), null, 10000, shared))
        assertEquals(fixed, AppPolicyResolver.resolve(config(name to fixed, other to fixed), null, 10000, shared))
        val blocked = config(name to fixed, other to pass)
        for (pkg in listOf(null, name, other)) {
            assertNull(AppPolicyResolver.effective(blocked, pkg, 10000, shared))
        }
    }

    @Test fun policiesOverrideDefaultsWithoutChangingSavedConfig() {
        val selected = global.copy(globalMode = false, targetPackages = setOf(other))
        assertSame(global, AppPolicyResolver.effective(global, name, 10000, setOf(name)))
        assertNull(AppPolicyResolver.effective(selected, name, 10000, setOf(name)))
        assertSame(selected, AppPolicyResolver.effective(selected, other, 10000, setOf(other)))
        val configured = config(name to fixed).copy(globalMode = false, fuzzyMode = "GRID_QUANTIZE")
        val point = AppPolicyResolver.effective(configured, name, 10000, setOf(name))!!
        assertEquals(1.0, point.wgs84Lat, 0.0)
        assertEquals(-2.0, point.wgs84Lng, 0.0)
        assertEquals(ConfigManager.CoordSystem.WGS84, point.coordSystem)
        assertEquals("", point.fuzzyMode)
        assertEquals("GRID_QUANTIZE", configured.fuzzyMode)
        val offset = AppPolicyResolver.effective(config(name to fuzzy), null, 10000, setOf(name))!!
        assertEquals("CIRCLE_ANCHOR", offset.fuzzyMode)
        assertEquals(3000L, offset.fuzzyRadius)
        assertNull(AppPolicyResolver.effective(config(name to route), name, 10000, setOf(name)))
        val ready = config(name to route).copy(routeStartTimeMs = 1L)
        assertTrue(AppPolicyResolver.effective(ready, name, 10000, setOf(name))!!.isRouteReady())
    }

    @Test fun boundedEncodingRejectsMalformedInputs() {
        val entries = (0..80).associate { "org.example.app$it" to fixed }
        assertEquals(entries.entries.take(64).associate { it.toPair() },
            AppPolicyResolver.decode(AppPolicyResolver.encode(entries)))
        val bad = mapOf(name to fixed.copy(lat = Double.NaN), other to fuzzy.copy(radius = 123L),
            "org.example.abc" to fixed.copy(lng = Double.POSITIVE_INFINITY),
            "invalid" to route, "org.example.bad\nother.pkg" to fixed, "org.example.cls" to fixed.copy(lat = -91.0))
        assertTrue(AppPolicyResolver.encode(bad).isEmpty())
        assertTrue(AppPolicyResolver.decode("bad\n$name|FIXED_POINT|NaN|1|1000\n$name|unknown|0|0|1000").isEmpty())
        val duplicate = config(name to fixed).appPolicies + "\n" + config(name to fuzzy).appPolicies
        assertEquals(pass, AppPolicyResolver.decode(duplicate)[name])
    }

    @Test fun aSharedUidDoesNotExpandTheSelectedPackages() {
        val shared = setOf(name, other)
        val selected = global.copy(globalMode = false, targetPackages = setOf(name))
        for (uid in listOf(10000, 110000, 1_010_000)) {
            assertSame(selected, AppPolicyResolver.effective(selected, name, uid, shared))
            assertNull(AppPolicyResolver.effective(selected, other, uid, shared))
            assertNull(AppPolicyResolver.effective(selected, null, uid, shared))
            val both = selected.copy(targetPackages = shared)
            assertSame(both, AppPolicyResolver.effective(both, null, uid, shared))
            val custom = both.copy(appPolicies = AppPolicyResolver.encode(mapOf(name to fixed)))
            assertNull(AppPolicyResolver.effective(custom, null, uid, shared))
            assertSame(custom, AppPolicyResolver.effective(custom, other, uid, shared))
            assertEquals(fixed, AppPolicyResolver.resolve(custom, name, uid, shared))
        }
    }
}
