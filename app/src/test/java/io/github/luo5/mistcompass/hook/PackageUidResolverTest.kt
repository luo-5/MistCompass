// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.config.AppPolicyResolver
import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.RestrictedPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageUidResolverTest {

    @Test
    fun emptyResolvedPackages_neverFailsOpenUnderGlobalMode() {
        val globalCfg = ConfigManager.MockConfig(
            workMode = ConfigManager.WorkMode.LSPOSED,
            enabled = true,
            globalMode = true
        )
        assertFalse(
            PackageUidResolver.evaluateTargetPackage(
                uid = 10234,
                resolvedPackages = emptySet(),
                fallbackPackageName = null,
                config = globalCfg
            )
        )
        assertFalse(
            PackageUidResolver.evaluateTargetPackage(
                uid = 10234,
                resolvedPackages = emptySet(),
                fallbackPackageName = "com.example.demo",
                config = globalCfg
            )
        )
        assertFalse(
            PackageUidResolver.evaluateTargetPackage(
                uid = 10234,
                resolvedPackages = emptySet(),
                fallbackPackageName = "com.alibaba.android.rimet",
                config = globalCfg
            )
        )
    }

    @Test
    fun respectsSystemUidMultiUserRestrictedAndSelf() {
        val globalCfg = ConfigManager.MockConfig(
            workMode = ConfigManager.WorkMode.LSPOSED,
            enabled = true,
            globalMode = true
        )
        val allowCfg = ConfigManager.MockConfig(
            workMode = ConfigManager.WorkMode.LSPOSED,
            enabled = true,
            globalMode = false,
            targetPackages = setOf("com.example.allowed")
        )
        // System UID (appId < 10000) and work-profile system UID (1001000)
        assertFalse(PackageUidResolver.evaluateTargetPackage(1000, setOf("com.example.allowed"), "com.example.allowed", globalCfg))
        assertFalse(PackageUidResolver.evaluateTargetPackage(101000, setOf("com.example.allowed"), "com.example.allowed", globalCfg))
        assertFalse(PackageUidResolver.evaluateTargetPackage(-1, setOf("com.example.allowed"), "com.example.allowed", globalCfg))

        // Work profile user 10 app UID (1010234 -> appId 10234)
        assertTrue(PackageUidResolver.evaluateTargetPackage(1010234, setOf("com.example.allowed"), null, allowCfg))
        assertFalse(PackageUidResolver.evaluateTargetPackage(1010234, setOf("com.example.other"), null, allowCfg))

        // Self & restricted package exclusion
        assertFalse(PackageUidResolver.evaluateTargetPackage(10234, setOf(ConfigManager.MODULE_PACKAGE_NAME), null, globalCfg))
        assertFalse(PackageUidResolver.evaluateTargetPackage(10234, setOf("com.eg.android.AlipayGphone"), null, globalCfg))
        assertFalse(PackageUidResolver.evaluateTargetPackage(10234, setOf("com.example.allowed", "com.alibaba.android.rimet"), null, allowCfg))
    }

    private val pkg = "org.example.mock"
    private val other = "org.example.other"
    private val base = ConfigManager.MockConfig(
        workMode = ConfigManager.WorkMode.LSPOSED, enabled = true, globalMode = true
    )
    private val fixed = Policy(Kind.FIXED_POINT, 1.0, 2.0)

    private fun effective(
        config: ConfigManager.MockConfig,
        name: String? = pkg,
        packages: Set<String> = setOf(pkg),
        uid: Int? = 1_010_234
    ) = PackageUidResolver.evaluateEffective(uid, name, packages, config)

    @Test
    fun runtimeResolutionRequiresVerifiedIdentityEvenWithExplicitPackage() {
        for (rules in listOf("", AppPolicyResolver.encode(mapOf(pkg to fixed)))) {
            val config = base.copy(appPolicies = rules)
            assertNull(effective(config.copy(enabled = false)))
            assertNull(effective(config.copy(workMode = ConfigManager.WorkMode.STANDALONE)))
            assertNull(effective(config, packages = emptySet()))
            assertNull(effective(config, name = other))
            for (uid in listOf(null, -1, 1000, 101_000)) assertNull(effective(config, uid = uid))
            for (excluded in RestrictedPackages.ALL + ConfigManager.MODULE_PACKAGE_NAME) {
                val shared = setOf(pkg, excluded)
                assertNull(effective(config, packages = shared))
                assertNull(effective(config, name = null, packages = shared))
            }
        }
    }

    @Test
    fun resolvedOverridesAndPassThroughApplyToBinderAndRegistrationPaths() {
        val unselected = base.copy(globalMode = false)
        assertNull(effective(unselected))
        val selected = unselected.copy(targetPackages = setOf(pkg))
        assertSame(selected, effective(selected))
        assertSame(base, effective(base, name = null))
        val custom = unselected.copy(
            fuzzyMode = "GRID_QUANTIZE", appPolicies = AppPolicyResolver.encode(mapOf(pkg to fixed))
        )
        for (name in listOf(pkg, null)) {
            val resolved = requireNotNull(effective(custom, name))
            assertEquals(1.0, resolved.wgs84Lat, 0.0)
            assertEquals(2.0, resolved.wgs84Lng, 0.0)
            assertEquals("", resolved.fuzzyMode)
        }
        val ambiguous = setOf(pkg, other)
        assertNull(effective(custom, name = null, packages = ambiguous))
        val pass = base.copy(appPolicies = AppPolicyResolver.encode(mapOf(other to Policy(Kind.PASSTHROUGH))))
        assertNull(effective(pass, name = other, packages = setOf(other)))
        assertNull(effective(pass, packages = ambiguous))
        assertNull(effective(pass, name = null, packages = ambiguous))
    }

    @Test fun verifiedPackageArraysRejectPartialResolution() {
        assertTrue(PackageUidResolver.verifiedPackages(arrayOf(pkg, null)).isEmpty())
        assertTrue(PackageUidResolver.verifiedPackages(arrayOf(pkg, "")).isEmpty())
        assertTrue(PackageUidResolver.verifiedPackages(arrayOf(pkg, 5)).isEmpty())
        assertEquals(setOf(pkg, other), PackageUidResolver.verifiedPackages(arrayOf(pkg, other, pkg)))
    }

    @Test fun noFallbackWithoutCompleteTrustedUidMembership() {
        for (uid in listOf(null, -1, 9999, 109999, 1_009_999)) {
            assertFalse(PackageUidResolver.evaluateTargetPackage(uid, setOf(pkg), pkg, base))
        }
        for (uid in listOf(10000, 110000, 1_010_000)) {
            for (packages in listOf(emptySet(), setOf(other), setOf(pkg, "invalid"))) {
                assertFalse(PackageUidResolver.evaluateTargetPackage(uid, packages, pkg, base))
            }
        }
    }
}
