// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator.Reason
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator.Runtime
import io.github.luo5.mistcompass.hook.PackageUidResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EffectiveScopeEvaluatorTest {
    private val ready = Runtime(true, true, true, true)
    private val pkg = "org.example.debug"
    private val cfg = ConfigManager.MockConfig(enabled = true, workMode = WorkMode.LSPOSED, targetPackages = setOf(pkg))

    private fun reason(
        config: ConfigManager.MockConfig = cfg,
        name: String = pkg,
        uid: Int? = 10000,
        state: Runtime = ready,
        packages: Set<String> = setOf(name)
    ) = EffectiveScopeEvaluator.evaluate(config, name, uid, state, packages)

    @Test fun allRestrictionsOverrideBothScopesAndSharedUid() {
        assertEquals(20, RestrictedPackages.ALL.size)
        for (restricted in RestrictedPackages.ALL) {
            for (global in listOf(false, true)) {
                val c = cfg.copy(targetPackages = setOf(pkg, restricted), globalMode = global)
                assertEquals(Reason.RESTRICTED, reason(c, restricted))
                assertEquals(Reason.RESTRICTED, reason(c, packages = setOf(pkg, restricted)))
                assertFalse(PackageUidResolver.evaluateTargetPackage(10000, setOf(restricted), restricted, c))
                assertFalse(PackageUidResolver.evaluateTargetPackage(10000, setOf(pkg, restricted), pkg, c))
                assertFalse(restricted in ConfigManager.normalizeConfig(c).targetPackages)
            }
        }
    }

    @Test fun coreSelfUnknownAndMultiUser() {
        assertEquals(Reason.CORE, reason(uid = 109999))
        assertEquals(Reason.CORE, reason(uid = 0))
        assertEquals(Reason.SELF, reason(name = ConfigManager.MODULE_PACKAGE_NAME))
        assertEquals(Reason.SELF, reason(packages = setOf(pkg, ConfigManager.MODULE_PACKAGE_NAME)))
        assertEquals(Reason.SELECTED, reason(uid = 110000))
        assertEquals(Reason.UNKNOWN, reason(uid = null))
        assertEquals(Reason.UNKNOWN, reason(uid = -1))
        assertEquals(Reason.UNKNOWN, reason(name = " "))
        assertEquals(Reason.UNKNOWN, reason(packages = emptySet()))
    }

    @Test fun enhancedRuntimeAndScope() {
        assertEquals(Reason.DISABLED, reason(cfg.copy(enabled = false)))
        assertEquals(Reason.OUTSIDE, reason(name = "org.example.other"))
        assertEquals(Reason.SELECTED, reason(name = "org.example.other", packages = setOf("org.example.other", pkg)))
        assertEquals(Reason.GLOBAL, reason(cfg.copy(globalMode = true), "org.example.other"))
        assertEquals(Reason.MODULE_UNCONFIRMED, reason(state = ready.copy(moduleResponded = false)))
        assertEquals(Reason.CONFIG_UNAVAILABLE, reason(state = ready.copy(configReadable = false)))
    }

    @Test fun standaloneRuntime() {
        val c = cfg.copy(workMode = WorkMode.STANDALONE, targetPackages = emptySet())
        assertEquals(Reason.STANDALONE, reason(c, state = ready.copy(moduleResponded = false)))
        assertEquals(Reason.PERMISSION, reason(c, state = ready.copy(mockAllowed = false)))
        assertEquals(Reason.STOPPED, reason(c, state = ready.copy(running = false)))
    }
}
