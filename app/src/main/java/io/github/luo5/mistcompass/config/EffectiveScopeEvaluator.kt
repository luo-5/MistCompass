// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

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
        MODULE_UNCONFIRMED, CONFIG_UNAVAILABLE, STANDALONE, GLOBAL, SELECTED, OUTSIDE
    }

    fun evaluate(
        config: MockConfig,
        packageName: String,
        uid: Int?,
        runtime: Runtime,
        uidPackages: Set<String> = setOf(packageName)
    ): Reason {
        val pkg = packageName.trim()
        if (RestrictedPackages.isRestricted(pkg) || RestrictedPackages.isAnyRestricted(uidPackages)) {
            return Reason.RESTRICTED
        }
        if (pkg == ConfigManager.MODULE_PACKAGE_NAME || ConfigManager.MODULE_PACKAGE_NAME in uidPackages) {
            return Reason.SELF
        }
        if (uid == null || uid < 0 || pkg.isBlank()) return Reason.UNKNOWN
        if (uid % 100_000 < 10_000) return Reason.CORE
        if (pkg !in uidPackages) return Reason.UNKNOWN
        if (!config.enabled) return Reason.DISABLED
        if (config.workMode == WorkMode.STANDALONE) {
            return when {
                !runtime.mockAllowed -> Reason.PERMISSION
                !runtime.running -> Reason.STOPPED
                else -> Reason.STANDALONE
            }
        }
        return when {
            !config.globalMode && uidPackages.none { it in config.targetPackages } -> Reason.OUTSIDE
            !runtime.moduleResponded -> Reason.MODULE_UNCONFIRMED
            !runtime.configReadable -> Reason.CONFIG_UNAVAILABLE
            config.globalMode -> Reason.GLOBAL
            else -> Reason.SELECTED
        }
    }
}
