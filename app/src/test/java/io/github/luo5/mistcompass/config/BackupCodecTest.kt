// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.util.RouteLoopMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupCodecTest {
    private fun decode(json: String) = BackupCodec.decode(json.toByteArray())

    @Test fun fullRoundTripExcludesRuntimeState() {
        val cfg = ConfigManager.normalizeConfig(MockConfig(
            workMode = WorkMode.LSPOSED, globalMode = true, targetPackages = setOf("org.example.test"),
            inputLat = -2.5, inputLng = 1.2, coordSystem = CoordSystem.WGS84, accuracyMinMeters = 2.2f,
            accuracyMaxMeters = 42f, jitterMeters = 0.7, altitudeMeters = -31.0, pushIntervalMs = 1500L,
            blockWifiScan = false, blockCellInfo = false, stopMinutes = 30L, stopAfterRoute = true,
            routeEnabled = true, routePath = "1,2\n3,4\n4,5", routeRate = 2f, routeLoopMode = RouteLoopMode.ONCE,
            routeStartInputLat = 1.0, routeStartInputLng = 2.0, routeEndInputLat = 4.0, routeEndInputLng = 5.0,
            routeSpeedMps = 3.1f, routePaused = true, routeOffsetMs = 112L
        ))
        val active = cfg.copy(enabled = true, routeStartTimeMs = 100, routeStartElapsedMs = 200,
            stopAtWall = 300, stopAtElapsed = 400, updatedAt = 500, configVersion = 12)
        val result = decode(BackupCodec.encode(mapOf("A" to active, "B" to MockConfig())))
        assertEquals(0, result.filtered)
        assertEquals(cfg, result.items["A"])
        assertFalse(result.items.getValue("B").enabled)
        assertTrue(decode(BackupCodec.encode(emptyMap())).items.isEmpty())
    }

    @Test fun importAndExportEnforceAllExclusions() {
        assertEquals(20, RestrictedPackages.ALL.size)
        val packages = RestrictedPackages.ALL + "org.example.test"
        val raw = JSONObject(BackupCodec.encode(mapOf("A" to MockConfig(targetPackages = packages))))
        assertEquals(1, raw.getJSONArray("profiles").getJSONObject(0).getJSONArray("targetPackages").length())
        raw.getJSONArray("profiles").getJSONObject(0).put("targetPackages", JSONArray(packages.toList()))
        val result = decode(raw.toString())
        assertEquals(20, result.filtered)
        assertEquals(setOf("org.example.test"), result.items.getValue("A").targetPackages)
    }

    @Test fun sanitizeInvalidValuesAndDiscardUntrustedFlags() {
        val result = decode("""{"schemaVersion":1,"profiles":[{"name":"B","enabled":true,"consent":true,
            "targetPackages":["broken",null,"org.example.test"],"routePath":"NaN,1\n0,0","routeRate":7,
            "stopMinutes":-8,"jitterMeters":"Infinity","altitudeMeters":999999,"pushIntervalMs":1,
            "inputLat":999,"stripMockFlags":"true","globalMode":1}]}""")
        val c = result.items.getValue("B")
        assertFalse(c.enabled || c.stripMockFlags || c.globalMode)
        assertEquals(500L, c.pushIntervalMs)
        assertEquals(10000.0, c.altitudeMeters, 0.0)
        assertEquals(0L, c.stopMinutes)
        assertEquals(1f, c.routeRate, 0f)
        assertEquals("", c.routePath)
        assertEquals(MockConfig().inputLat, c.inputLat, 0.0)
        assertEquals(2.5, c.jitterMeters, 0.0)
        assertEquals(setOf("org.example.test"), c.targetPackages)
        assertTrue(result.filtered >= 10)
    }

    @Test fun policyBackupsStripEveryRestrictedBinding() {
        val original = JSONObject(BackupCodec.encode(mapOf("one" to MockConfig())))
        val row = original.getJSONArray("profiles").getJSONObject(0)
        val names = RestrictedPackages.ALL + ConfigManager.MODULE_PACKAGE_NAME + "org.example.allowed"
        row.put("appPolicies", names.joinToString("\n") { "$it|FIXED_POINT|1.0|2.0|1000" })
        val result = decode(original.toString())
        assertTrue(result.filtered > 0)
        val safe = result.items.getValue("one")
        assertEquals(setOf("org.example.allowed"), safe.policies.keys)
        assertEquals(safe, decode(BackupCodec.encode(result.items)).items.getValue("one"))
    }

    @Test fun rejectBrokenOversizedAndAmbiguousDocuments() {
        for (bad in listOf("", "{}", "[]", "{schemaVersion:1,profiles:[]}",
            """{"schemaVersion":"1","profiles":[]}""", """{"schemaVersion":1,"profiles":[]} garbage""",
            """{"schemaVersion":2,"profiles":[]}""", """{"schemaVersion":1,"profiles":[null]}""",
            """{"schemaVersion":1,"profiles":[{"name":"A"},{"name":" A "}]}""",
            """{"schemaVersion":1,"profiles":[{"name":""}]}""", """{"schemaVersion":1,"profiles":[],}""",
            """{"schemaVersion":1,"profiles":[],"profiles":[]}""", "[".repeat(10000) + "]".repeat(10000)
        )) assertThrows(IllegalArgumentException::class.java) { decode(bad) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(ByteArray(BackupCodec.MAX_BYTES + 1)) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.encode((0..64).associate { "$it" to MockConfig() }) }
    }

    @Test fun strictUtf8AndEscapedUnicodeNamesRoundTrip() {
        val valid = """{"schemaVersion":1,"profiles":[{"name":"\uD83D\uDCCD"}]}"""
        assertEquals("📍", decode("\uFEFF$valid").items.keys.single())
        val malformed = valid.replace("\\uD83D\\uDCCD", "\\uD83D")
        assertThrows(IllegalArgumentException::class.java) { decode(malformed) }
        val prefix = """{"schemaVersion":1,"profiles":[{"name":"""".toByteArray()
        val suffix = """"}]}""".toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(prefix + byteArrayOf(0xc3.toByte()) + suffix)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(mapOf("\uD800" to MockConfig()))
        }
    }

    @Test fun boundedFieldsNumbersAndTotalValues() {
        fun wrapped(field: String) = """{"schemaVersion":1,"profiles":[{"name":"A",$field}]}"""
        for (extra in listOf(
            """"inputLat":1e999""",
            """"inputLng":${"9".repeat(65)}""",
            """"routePath":"${"x".repeat(120001)}"""",
            """"appPolicies":"${"a".repeat(24577)}"""",
            """"${"x".repeat(65)}":true""",
            """"other":[${"0,".repeat(16384)}0]"""
        )) assertThrows(IllegalArgumentException::class.java) { decode(wrapped(extra)) }
    }

    @Test fun maximumProfileBatchKeepsUtf8AndAllPackageExclusions() {
        val targets = (1..200).map { "org.example.test$it" }.toSet()
        val restricted = RestrictedPackages.ALL
        val profiles = (1..64).associate { "场景$it" to MockConfig(
            workMode = WorkMode.LSPOSED, globalMode = it % 2 == 0,
            targetPackages = restricted + ConfigManager.MODULE_PACKAGE_NAME + targets,
            appPolicies = restricted.joinToString("\n") { name -> "$name|FIXED_POINT|1.0|2.0|1000" }
        ) }
        val loaded = decode(BackupCodec.encode(profiles))
        assertEquals(64, loaded.items.size)
        for (item in loaded.items.values) {
            assertTrue(item.policies.isEmpty())
            assertEquals(targets, item.targetPackages)
            assertFalse(item.enabled)
        }
    }
}
