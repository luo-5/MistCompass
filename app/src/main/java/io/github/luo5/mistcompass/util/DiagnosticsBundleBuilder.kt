// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator
import io.github.luo5.mistcompass.config.RestrictedPackages

/** Only release metadata, switches and aggregate counts may leave this boundary. */
object DiagnosticsBundleBuilder {
    private val versionPattern = Regex("""[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}""")
    private val knownAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "riscv64")

    fun build(
        config: MockConfig,
        runtime: EffectiveScopeEvaluator.Runtime,
        version: String,
        sdk: Int,
        abi: String,
        worldReadable: Boolean,
        notifications: Boolean,
        consent: Boolean
    ): String {
        val safeVersion = version.takeIf { it.length in 5..11 && versionPattern.matches(it) } ?: "unknown"
        val safeSdk = sdk.takeIf { it in 29..99 }?.toString() ?: "unknown"
        val safeAbi = abi.takeIf { it.length in 3..11 && it in knownAbis } ?: "unknown"
        val enhanced = config.workMode == ConfigManager.WorkMode.LSPOSED
        val fuzzy = enhanced && (config.fuzzyMode == "CIRCLE_ANCHOR" ||
            config.fuzzyMode == "GRID_QUANTIZE" || config.policies.values.any { it.kind == Kind.FUZZY_PRIVACY })
        val selected = config.targetPackages.count {
            it != ConfigManager.MODULE_PACKAGE_NAME && !RestrictedPackages.isRestricted(it)
        }
        val timed = config.stopMinutes in 1..AutoStop.MAX_MINUTES
        val followsRoute = config.usesRoute()
        val atEnd = config.stopAfterRoute && followsRoute && config.routeLoopMode == RouteLoopMode.ONCE
        return buildString {
            appendLine("format=1")
            appendLine("app_version=$safeVersion")
            appendLine("sdk=$safeSdk")
            appendLine("abi=$safeAbi")
            appendLine("work_mode=${config.workMode.name}")
            appendLine("consent=$consent")
            appendLine("mock_location_allowed=${runtime.mockAllowed}")
            appendLine("notifications_allowed=$notifications")
            appendLine("world_readable=$worldReadable")
            appendLine("simulation_enabled=${config.enabled}")
            appendLine("service_running=${runtime.running}")
            appendLine("probe_responded=${runtime.moduleResponded}")
            appendLine("config_version_matches=${runtime.moduleResponded && runtime.configReadable}")
            appendLine("global_mode=${config.globalMode}")
            appendLine("selected_count=$selected")
            appendLine("policy_count=${config.policies.size}")
            appendLine("timer_enabled=$timed")
            appendLine("stop_after_route=${config.stopAfterRoute}")
            appendLine("auto_stop_enabled=${timed || atEnd}")
            appendLine("fuzzy_enabled=$fuzzy")
            appendLine("route_enabled=$followsRoute")
            appendLine("route_paused=${followsRoute && config.routePaused}")
        }
    }
}
