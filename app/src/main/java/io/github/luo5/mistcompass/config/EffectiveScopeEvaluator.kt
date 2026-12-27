// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode

object EffectiveScopeEvaluator {
    data class Runtime(
        val mockAllowed: Boolean,
        val running: Boolean,
        val moduleResponded: Boolean,
        val configReadable: Boolean
    )

    enum class Reason {
        UNKNOWN, RESTRICTED, SELF, CORE, DISABLED, PERMISSION, STOPPED,
        MODULE_UNCONFIRMED, CONFIG_UNAVAILABLE, STANDALONE, GLOBAL, SELECTED, OUTSIDE,
        APP_POLICY, EXPLICIT_PASS, POLICY_UNAVAILABLE
    }

    data class Finding(val reason: Reason, val policy: Policy? = null)

    fun evaluate(
        config: MockConfig,
        packageName: String,
        uid: Int?,
        runtime: Runtime,
        uidPackages: Set<String> = setOf(packageName)
    ): Reason = explain(config, packageName, uid, runtime, uidPackages).reason

    fun explain(
        config: MockConfig,
        packageName: String,
        uid: Int?,
        runtime: Runtime,
        uidPackages: Set<String>
    ): Finding {
        val pkg = packageName.trim()
        if (RestrictedPackages.isRestricted(pkg) || RestrictedPackages.isAnyRestricted(uidPackages)) {
            return Finding(Reason.RESTRICTED)
        }
        if (uid == null || uid < 0 || pkg.isBlank()) return Finding(Reason.UNKNOWN)
        if (uid % 100_000 < 10_000) return Finding(Reason.CORE)
        if (pkg == ConfigManager.MODULE_PACKAGE_NAME || ConfigManager.MODULE_PACKAGE_NAME in uidPackages) {
            return Finding(Reason.SELF)
        }
        if (pkg !in uidPackages) return Finding(Reason.UNKNOWN)
        if (!config.enabled) return Finding(Reason.DISABLED)
        if (config.workMode == WorkMode.STANDALONE) {
            return Finding(when {
                !runtime.mockAllowed -> Reason.PERMISSION
                !runtime.running -> Reason.STOPPED
                else -> Reason.STANDALONE
            })
        }

        val bindings = config.policies
        val policy = AppPolicyResolver.resolve(config, pkg, uid, uidPackages)
        if (policy.kind == Kind.PASSTHROUGH) {
            return Finding(when {
                uidPackages.any { bindings[it]?.kind == Kind.PASSTHROUGH } -> Reason.EXPLICIT_PASS
                pkg in bindings -> Reason.POLICY_UNAVAILABLE
                else -> Reason.OUTSIDE
            })
        }
        val reason = when {
            !runtime.moduleResponded -> Reason.MODULE_UNCONFIRMED
            !runtime.configReadable -> Reason.CONFIG_UNAVAILABLE
            pkg in bindings -> Reason.APP_POLICY
            config.globalMode -> Reason.GLOBAL
            else -> Reason.SELECTED
        }
        return Finding(reason, policy)
    }
}
