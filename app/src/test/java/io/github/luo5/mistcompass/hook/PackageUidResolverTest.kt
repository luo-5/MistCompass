// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.config.ConfigManager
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
        assertTrue(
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
}
