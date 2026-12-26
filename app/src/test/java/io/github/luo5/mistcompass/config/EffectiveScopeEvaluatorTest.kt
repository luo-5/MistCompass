// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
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
        val shared = setOf("org.example.other", pkg)
        assertEquals(Reason.OUTSIDE, reason(name = "org.example.other", packages = shared))
        assertEquals(Reason.SELECTED, reason(name = pkg, packages = shared))
        assertEquals(Reason.SELECTED, reason(cfg.copy(targetPackages = shared), "org.example.other", packages = shared))
        assertEquals(Reason.GLOBAL, reason(cfg.copy(globalMode = true), "org.example.other"))
        assertEquals(Reason.MODULE_UNCONFIRMED, reason(state = ready.copy(moduleResponded = false)))
        assertEquals(Reason.CONFIG_UNAVAILABLE, reason(state = ready.copy(configReadable = false)))
    }

    @Test fun perAppPolicyPrecedesDefaultsAndReportsConfiguredStrategy() {
        for (global in listOf(true, false)) {
            for (policy in listOf(Policy(Kind.FIXED_POINT, 1.0, 2.0), Policy(Kind.FUZZY_PRIVACY, radius = 3000L),
                Policy(Kind.ROUTE))) {
                val c = cfg.copy(globalMode = global, targetPackages = emptySet(), routeStartTimeMs = 1L,
                    appPolicies = AppPolicyResolver.encode(mapOf(pkg to policy)))
                val finding = EffectiveScopeEvaluator.explain(c, pkg, 110000, ready, setOf(pkg))
                assertEquals(Reason.APP_POLICY, finding.reason)
                assertEquals(policy.kind, finding.policy?.kind)
                if (policy.kind == Kind.FUZZY_PRIVACY) assertEquals(3000L, finding.policy?.radius)
                assertEquals(Reason.MODULE_UNCONFIRMED, reason(c, state = ready.copy(moduleResponded = false)))
                assertEquals(Reason.CONFIG_UNAVAILABLE, reason(c, state = ready.copy(configReadable = false)))
            }
        }
    }

    @Test fun hardExclusionsAndSharedPassOverrideEveryPolicy() {
        val other = "org.example.other"
        val c = cfg.copy(globalMode = true, appPolicies = AppPolicyResolver.encode(mapOf(
            pkg to Policy(Kind.FIXED_POINT, 1.0, 2.0), other to Policy(Kind.PASSTHROUGH)
        )))
        val missingRoute = cfg.copy(appPolicies = AppPolicyResolver.encode(mapOf(pkg to Policy(Kind.ROUTE))))
        assertEquals(Reason.POLICY_UNAVAILABLE, reason(missingRoute))
        assertEquals(Reason.EXPLICIT_PASS, reason(c, other))
        assertEquals(Reason.EXPLICIT_PASS, reason(c, packages = setOf(pkg, other)))
        assertEquals(Reason.UNKNOWN, reason(c, packages = emptySet()))
        assertEquals(Reason.SELF, reason(c, packages = setOf(pkg, ConfigManager.MODULE_PACKAGE_NAME)))
        assertEquals(Reason.CORE, reason(c, uid = 100001, packages = setOf(pkg, ConfigManager.MODULE_PACKAGE_NAME)))
        for (restricted in RestrictedPackages.ALL) {
            assertEquals(Reason.RESTRICTED, reason(c, uid = 100001, packages = setOf(pkg, other, restricted)))
            assertEquals(Reason.RESTRICTED, reason(c, uid = 110000, packages = setOf(pkg, restricted)))
        }
    }

    @Test fun standaloneRuntime() {
        val c = cfg.copy(workMode = WorkMode.STANDALONE, targetPackages = emptySet())
        assertEquals(Reason.STANDALONE, reason(c, state = ready.copy(moduleResponded = false)))
        assertEquals(Reason.PERMISSION, reason(c, state = ready.copy(mockAllowed = false)))
        assertEquals(Reason.STOPPED, reason(c, state = ready.copy(running = false)))
    }
}
