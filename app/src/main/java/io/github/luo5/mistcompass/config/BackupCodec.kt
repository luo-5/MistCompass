// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode
import java.nio.ByteBuffer
import org.json.JSONArray
import org.json.JSONObject

/** Only preferences are transferable. Runtime clocks, enabled state and consent stay local. */
object BackupCodec {
    const val MAX_BYTES = 512 * 1024
    private const val MAX_ITEMS = 64
    private const val MAX_NODES = 16_384
    private const val MAX_ROUTE_LENGTH = 120_000
    private const val MAX_POLICY_LENGTH = AppPolicyResolver.MAX_POLICIES * 384
    private const val MAX_PACKAGES = 512
    private val scalar = Regex("""true|false|null|-?(?:0|[1-9][0-9]{0,63})(?:\.[0-9]{1,64})?(?:[eE][+-]?[0-9]{1,4})?""")
    data class Result(val items: Map<String, MockConfig>, val filtered: Int)

    private fun name(value: String) = value.trim().also {
        require(it.length in 1..64 && it.none(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(it))
    }

    fun encode(items: Map<String, MockConfig>): String {
        require(items.size <= MAX_ITEMS)
        val profiles = JSONArray()
        val names = mutableSetOf<String>()
        var bytes = 0
        for ((rawName, raw) in items) {
            require(rawName.length <= 256)
            val key = name(rawName)
            require(names.add(key))
            require(raw.targetPackages.size <= MAX_PACKAGES && raw.targetPackages.all { it.length <= 255 })
            require(raw.routePath.length <= MAX_ROUTE_LENGTH && raw.appPolicies.length <= MAX_POLICY_LENGTH)
            val allowed = RestrictedPackages.filterAllowed(raw.targetPackages).first - ConfigManager.MODULE_PACKAGE_NAME
            val item = fields(ConfigManager.normalizeConfig(raw.copy(targetPackages = allowed))).put("name", key)
            bytes += item.toString().toByteArray().size
            require(bytes <= MAX_BYTES)
            profiles.put(item)
        }
        return JSONObject().put("schemaVersion", 1).put("profiles", profiles).toString()
            .also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    private fun fields(c: MockConfig) = JSONObject().apply {
        put("workMode", c.workMode.name)
        put("fuzzyMode", c.fuzzyMode)
        put("appPolicies", c.appPolicies)
        put("fuzzyRadius", c.fuzzyRadius)
        put("globalMode", c.globalMode)
        put("targetPackages", JSONArray(c.targetPackages.toList()))
        put("inputLat", c.inputLat)
        put("inputLng", c.inputLng)
        put("coordSystem", c.coordSystem.name)
        put("accuracyMinMeters", c.accuracyMinMeters.toDouble())
        put("accuracyMaxMeters", c.accuracyMaxMeters.toDouble())
        put("jitterMeters", c.jitterMeters)
        put("altitudeMeters", c.altitudeMeters)
        put("pushIntervalMs", c.pushIntervalMs)
        put("blockWifiScan", c.blockWifiScan)
        put("blockCellInfo", c.blockCellInfo)
        put("stripMockFlags", c.stripMockFlags)
        put("stopMinutes", c.stopMinutes)
        put("stopAfterRoute", c.stopAfterRoute)
        put("routeEnabled", c.routeEnabled)
        put("routeStartInputLat", c.routeStartInputLat)
        put("routeStartInputLng", c.routeStartInputLng)
        put("routeEndInputLat", c.routeEndInputLat)
        put("routeEndInputLng", c.routeEndInputLng)
        put("routeSpeedMps", c.routeSpeedMps.toDouble())
        put("routeLoopMode", c.routeLoopMode.name)
        put("routePath", c.routePath)
        put("routeRate", c.routeRate.toDouble())
        put("routePaused", c.routePaused)
        put("routeOffsetMs", c.routeOffsetMs)
    }

    fun decode(bytes: ByteArray): Result {
        require(bytes.size in 1..MAX_BYTES)
        try {
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            JsonSyntax(text).check()
            val root = JSONObject(text)
            require(root.opt("schemaVersion") == 1)
            val profiles = root.getJSONArray("profiles")
            require(profiles.length() <= MAX_ITEMS)
            val items = linkedMapOf<String, MockConfig>()
            var filtered = 0
            for (i in 0 until profiles.length()) {
                val item = profiles.getJSONObject(i)
                val key = name(item.opt("name") as String)
                require(key !in items)
                val raw = read(item)
                val normalized = ConfigManager.normalizeConfig(raw)
                val original = item.optJSONArray("targetPackages")
                if (original != null) filtered += original.length() - normalized.targetPackages.size
                val clean = fields(normalized)
                for (field in item.keys()) {
                    if (field == "name" || (field == "targetPackages" && original != null)) continue
                    val before = item.opt(field)
                    val after = clean.opt(field)
                    if (before is Number && after is Number) {
                        if (before.toDouble() != after.toDouble()) filtered++
                    } else if (before != after) filtered++
                }
                items[key] = normalized
            }
            return Result(items, filtered)
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid profile backup")
        }
    }

    private fun read(item: JSONObject): MockConfig {
        val defaults = MockConfig()
        fun number(key: String, default: Double) =
            (item.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: default
        fun long(key: String, default: Long) =
            (item.opt(key) as? Number)?.toString()?.toLongOrNull() ?: default
        fun flag(key: String, default: Boolean = false) = item.opt(key) as? Boolean ?: default
        val packages = linkedSetOf<String>()
        item.optJSONArray("targetPackages")?.let { array ->
            require(array.length() <= MAX_PACKAGES)
            for (i in 0 until array.length()) {
                val pkg = (array.opt(i) as? String)?.trim() ?: continue
                if (pkg.length <= 255 && pkg != ConfigManager.MODULE_PACKAGE_NAME) packages.add(pkg)
            }
        }
        return MockConfig(
            workMode = WorkMode.entries.firstOrNull { it.name == item.opt("workMode") } ?: defaults.workMode,
            fuzzyMode = item.opt("fuzzyMode") as? String ?: "",
            appPolicies = item.opt("appPolicies") as? String ?: "",
            fuzzyRadius = long("fuzzyRadius", 1000L),
            globalMode = flag("globalMode"),
            targetPackages = RestrictedPackages.filterAllowed(packages).first,
            inputLat = number("inputLat", defaults.inputLat),
            inputLng = number("inputLng", defaults.inputLng),
            coordSystem = CoordSystem.entries.firstOrNull { it.name == item.opt("coordSystem") } ?: defaults.coordSystem,
            accuracyMinMeters = number("accuracyMinMeters", 5.0).toFloat(),
            accuracyMaxMeters = number("accuracyMaxMeters", 15.0).toFloat(),
            jitterMeters = number("jitterMeters", defaults.jitterMeters),
            altitudeMeters = number("altitudeMeters", defaults.altitudeMeters),
            pushIntervalMs = long("pushIntervalMs", defaults.pushIntervalMs),
            blockWifiScan = flag("blockWifiScan", true),
            blockCellInfo = flag("blockCellInfo", true),
            stripMockFlags = flag("stripMockFlags"),
            stopMinutes = long("stopMinutes", 0),
            stopAfterRoute = flag("stopAfterRoute"),
            routeEnabled = flag("routeEnabled"),
            routeStartInputLat = number("routeStartInputLat", defaults.routeStartInputLat),
            routeStartInputLng = number("routeStartInputLng", defaults.routeStartInputLng),
            routeEndInputLat = number("routeEndInputLat", defaults.routeEndInputLat),
            routeEndInputLng = number("routeEndInputLng", defaults.routeEndInputLng),
            routeSpeedMps = number("routeSpeedMps", defaults.routeSpeedMps.toDouble()).toFloat(),
            routeLoopMode = RouteLoopMode.entries.firstOrNull { it.name == item.opt("routeLoopMode") } ?: defaults.routeLoopMode,
            routePath = item.opt("routePath") as? String ?: "",
            routeRate = number("routeRate", 1.0).toFloat(),
            routePaused = flag("routePaused"),
            routeOffsetMs = long("routeOffsetMs", 0)
        )
    }

    // Android JSONObject accepts comments, unquoted keys and trailing data. Validate JSON
    // grammar and nesting before passing untrusted documents to its recursive parser.
    private class JsonSyntax(private val text: String) {
        private var index = 0
        private var nodes = 0

        fun check() {
            value(0)
            skipSpaces()
            require(index == text.length)
        }

        private fun skipSpaces() {
            while (index < text.length && text[index] in " \r\n\t") index++
        }

        private fun take(c: Char): Boolean {
            skipSpaces()
            if (text.getOrNull(index) != c) return false
            index++
            return true
        }

        private fun string(limit: Int) {
            require(take('"'))
            var length = 0
            var expectingLow = false
            while (true) {
                var c = text[index++]
                if (c == '"') {
                    require(!expectingLow)
                    return
                }
                require(c >= ' ' && ++length <= limit)
                if (c == '\\') {
                    val escaped = text[index++]
                    if (escaped == 'u') {
                        var code = 0
                        repeat(4) {
                            val digit = text[index++]
                            require(digit in "0123456789abcdefABCDEF")
                            code = code * 16 + digit.digitToInt(16)
                        }
                        c = code.toChar()
                    } else require(escaped in "\"\\/bfnrt")
                }
                require(c.isLowSurrogate() == expectingLow)
                expectingLow = c.isHighSurrogate()
            }
        }

        private fun value(depth: Int, stringLimit: Int = 1024) {
            require(depth <= 8 && ++nodes <= MAX_NODES)
            skipSpaces()
            when (text[index]) {
                '{' -> {
                    index++
                    if (take('}')) return
                    val keys = mutableSetOf<String>()
                    do {
                        skipSpaces()
                        val start = index
                        string(64)
                        val key = org.json.JSONTokener(text.substring(start, index)).nextValue() as String
                        require(keys.add(key) && take(':'))
                        val limit = when (key) {
                            "routePath" -> MAX_ROUTE_LENGTH
                            "appPolicies" -> MAX_POLICY_LENGTH
                            "name" -> 256
                            else -> 1024
                        }
                        value(depth + 1, limit)
                    } while (take(','))
                    require(take('}'))
                }
                '[' -> {
                    index++
                    if (take(']')) return
                    do { value(depth + 1) } while (take(','))
                    require(take(']'))
                }
                '"' -> string(stringLimit)
                else -> {
                    val match = requireNotNull(scalar.matchAt(text, index))
                    val token = match.value
                    require(token.length <= 64)
                    if (token[0] == '-' || token[0] in '0'..'9') {
                        require(token.toDoubleOrNull()?.isFinite() == true)
                    }
                    index = match.range.last + 1
                }
            }
        }
    }
}
