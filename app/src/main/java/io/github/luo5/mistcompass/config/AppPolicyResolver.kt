// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.CoordinateConverter

object AppPolicyResolver {
    const val MAX_POLICIES = 64
    enum class Kind { FIXED_POINT, FUZZY_PRIVACY, ROUTE, PASSTHROUGH }

    data class Policy(
        val kind: Kind,
        val lat: Double = 0.0,
        val lng: Double = 0.0,
        val radius: Long = 1000L
    )

    private val pass = Policy(Kind.PASSTHROUGH)
    private val packagePattern = Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+""")

    private fun eligible(name: String) = name.length <= 255 && name != ConfigManager.MODULE_PACKAGE_NAME &&
        !RestrictedPackages.isRestricted(name) && packagePattern.matches(name)

    private fun clean(policy: Policy): Policy? {
        if (!CoordinateConverter.isValidCoordinate(policy.lat, policy.lng)) return null
        return when (policy.kind) {
            Kind.FIXED_POINT -> Policy(Kind.FIXED_POINT, policy.lat, policy.lng)
            Kind.FUZZY_PRIVACY -> if (policy.radius == ConfigManager.cleanRadius(policy.radius)) {
                Policy(Kind.FUZZY_PRIVACY, radius = policy.radius)
            } else null
            Kind.ROUTE -> Policy(Kind.ROUTE)
            Kind.PASSTHROUGH -> pass
        }
    }

    fun encode(items: Map<String, Policy>): String = items.asSequence()
        .filter { eligible(it.key) }
        .mapNotNull { (name, item) ->
            val p = clean(item) ?: return@mapNotNull null
            "$name|${p.kind}|${p.lat}|${p.lng}|${p.radius}"
        }
        .take(MAX_POLICIES)
        .joinToString("\n")

    fun decode(raw: String): Map<String, Policy> {
        if (raw.isEmpty() || raw.length > MAX_POLICIES * 384) return emptyMap()
        val result = linkedMapOf<String, Policy>()
        for (line in raw.lineSequence()) {
            if (line.length > 384) continue
            val fields = line.split('|', limit = 6)
            if (fields.size != 5) continue
            val name = fields[0]
            if (!eligible(name) || (name !in result && result.size >= MAX_POLICIES)) continue
            val kind = Kind.entries.firstOrNull { it.name == fields[1] } ?: continue
            val lat = fields[2].toDoubleOrNull() ?: continue
            val lng = fields[3].toDoubleOrNull() ?: continue
            val radius = fields[4].toLongOrNull() ?: continue
            val policy = clean(Policy(kind, lat, lng, radius)) ?: continue
            result[name] = if (name in result) pass else policy
        }
        return result.toMap()
    }

    /** A null decision inherits the saved location strategy. */
    private fun decision(config: MockConfig, pkg: String?, uid: Int?, packages: Set<String>): Policy? {
        if (config.workMode != ConfigManager.WorkMode.LSPOSED || !config.enabled) return pass
        if (uid == null || uid < 0 || uid % 100_000 < 10_000) return pass
        if (packages.isEmpty() || packages.any { !eligible(it) }) return pass
        if (pkg != null && pkg !in packages) return pass

        val bindings = config.policies
        if (packages.any { bindings[it]?.kind == Kind.PASSTHROUGH }) return pass
        val explicit = bindings[pkg ?: packages.first()]
        // For UID-only callbacks a mixed set of policies cannot identify the intended recipient.
        if (pkg == null && packages.any { bindings[it] != explicit }) return pass
        if (explicit != null) {
            if (explicit.kind == Kind.ROUTE && !config.hasValidRoute()) return pass
            return explicit
        }
        // An identified caller can only use its own selection. If Binder exposes
        // only a UID, every package sharing it must agree on the default scope.
        if (config.globalMode) return null
        val selected = if (pkg != null) pkg in config.targetPackages
            else packages.all { it in config.targetPackages }
        return if (selected) null else pass
    }

    fun resolve(config: MockConfig, pkg: String?, uid: Int?, packages: Set<String>): Policy =
        decision(config, pkg, uid, packages) ?: when {
            config.fuzzyMode.isNotEmpty() -> Policy(Kind.FUZZY_PRIVACY, radius = config.fuzzyRadius)
            config.isRouteReady() -> Policy(Kind.ROUTE)
            else -> Policy(Kind.FIXED_POINT, config.wgs84Lat, config.wgs84Lng)
        }

    fun effective(config: MockConfig, pkg: String?, uid: Int?, packages: Set<String>): MockConfig? {
        val choice = decision(config, pkg, uid, packages) ?: return config
        return when (choice.kind) {
            Kind.PASSTHROUGH -> null
            Kind.FIXED_POINT -> config.copy(
                inputLat = choice.lat, inputLng = choice.lng, coordSystem = ConfigManager.CoordSystem.WGS84,
                wgs84Lat = choice.lat, wgs84Lng = choice.lng, routeEnabled = false, fuzzyMode = "",
                joystickSpeed = 0f, joystickBearing = 0f, joystickElapsed = 0L
            )
            Kind.FUZZY_PRIVACY -> config.copy(
                routeEnabled = false, fuzzyMode = config.fuzzyMode.ifEmpty { "CIRCLE_ANCHOR" },
                fuzzyRadius = choice.radius
            )
            Kind.ROUTE -> if (config.isRouteReady() && config.fuzzyMode.isEmpty()) config
                else config.copy(routeEnabled = true, fuzzyMode = "")
        }
    }
}
