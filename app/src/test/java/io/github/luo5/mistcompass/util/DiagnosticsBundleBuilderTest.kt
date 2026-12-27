// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.config.AppPolicyResolver
import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AppPolicyResolver.Policy
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator.Runtime
import io.github.luo5.mistcompass.config.RestrictedPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsBundleBuilderTest {
    private fun report(
        config: MockConfig = MockConfig(),
        runtime: Runtime = Runtime(true, false, true, true),
        version: String = "0.0.2",
        sdk: Int = 35,
        abi: String = "arm64-v8a"
    ) = DiagnosticsBundleBuilder.build(
        config, runtime, version, sdk, abi, worldReadable = true, notifications = false, consent = true
    )

    @Test fun arbitraryImportedTextAndOversizeMetadataNeverAddReportFields() {
        val expected = report(version = "", abi = "")
        for (secret in listOf("\r\nlocation=45.6789", "\u0000pkg=private", "A".repeat(150000))) {
            val cfg = MockConfig(appPolicies = secret, routePath = secret, fuzzyMode = secret,
                fuzzySalt = Long.MAX_VALUE, joystickElapsed = Long.MAX_VALUE, joystickBearing = 77.88f)
            assertEquals(expected, report(cfg, version = secret, abi = secret))
        }
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "riscv64")) {
            assertTrue("abi=$abi\n" in report(abi = abi))
        }
    }

    @Test
    fun outputUsesOnlyOrderedWhitelistedFields() {
        assertEquals(
            """
            format=1
            app_version=0.0.2
            sdk=35
            abi=arm64-v8a
            work_mode=STANDALONE
            consent=true
            mock_location_allowed=true
            notifications_allowed=false
            world_readable=true
            simulation_enabled=false
            service_running=false
            probe_responded=true
            config_version_matches=true
            global_mode=false
            selected_count=0
            policy_count=0
            timer_enabled=false
            stop_after_route=false
            auto_stop_enabled=false
            fuzzy_enabled=false
            route_enabled=false
            route_paused=false
            """.trimIndent() + "\n",
            report()
        )
    }

    @Test
    fun sensitiveInputsCannotChangeReportContentBeyondCounts() {
        val tileUrl = "https://tiles.example.invalid/secret/{z}/{x}/{y}"
        val policy = AppPolicyResolver.encode(
            mapOf("org.example.classified" to Policy(Kind.FIXED_POINT, 12.345678, -23.456789))
        )
        val config = MockConfig(
            workMode = WorkMode.LSPOSED,
            targetPackages = setOf("org.example.private", ConfigManager.MODULE_PACKAGE_NAME) + RestrictedPackages.ALL,
            inputLat = 12.345678, inputLng = -23.456789,
            wgs84Lat = 12.345678, wgs84Lng = -23.456789,
            routeStartWgsLat = 34.567891, routeEndWgsLng = 45.678912,
            routePath = "34.567891,45.678912\n12.345678,-23.456789",
            fuzzySalt = 910234567L, updatedAt = 810234567L, configVersion = 710234567L,
            stopAtElapsed = 610234567L, stopAtWall = 510234567L,
            appPolicies = "$policy\n$tileUrl\nFavorite_Name\nRecent_Place",
            fuzzyMode = "Serial_Example"
        )
        val output = report(config)
        val secrets = listOf(
            "12.345678", "23.456789", "34.567891", "45.678912", "10234567", "https", "tiles.example",
            "org.example", "Serial_Example", "Favorite_Name", "Recent_Place"
        ) + config.targetPackages
        for (secret in secrets) assertFalse(output.contains(secret))
        assertEquals(
            report(MockConfig(
                workMode = WorkMode.LSPOSED,
                targetPackages = setOf("org.example.other"),
                appPolicies = AppPolicyResolver.encode(mapOf("org.example.other" to Policy(Kind.FIXED_POINT)))
            )),
            output
        )
        assertTrue("selected_count=1\n" in output)
    }

    @Test
    fun metadataRejectsUnrecognizedAbiVersionAndSdkWithoutEchoingThem() {
        val expected = report().replace("0.0.2", "unknown").replace("arm64-v8a", "unknown")
            .replace("sdk=35", "sdk=unknown")
        for (text in listOf("0.0.2\nextra=1", "arm64-v8a\r", "0.0.2-secret", "12.345678", "sample.serial", "")) {
            for (sdk in listOf(Int.MIN_VALUE, 0, Int.MAX_VALUE)) {
                assertEquals(expected, report(version = text, sdk = sdk, abi = text))
            }
        }
        assertTrue("abi=x86_64\n" in report(abi = "x86_64"))
    }

    @Test
    fun probeResponseAndMatchingVersionAreDistinct() {
        for (responded in listOf(false, true)) {
            for (matches in listOf(false, true)) {
                val output = report(runtime = Runtime(false, true, responded, matches))
                assertTrue("probe_responded=$responded\n" in output)
                assertTrue("config_version_matches=${responded && matches}\n" in output)
                assertTrue("service_running=true\n" in output)
            }
        }
    }

    @Test
    fun reportsLocalAndPerAppTimersRoutesAndPrivacyWithoutPolicyDetails() {
        val config = MockConfig(
            workMode = WorkMode.LSPOSED, stopAfterRoute = true, routeLoopMode = RouteLoopMode.ONCE,
            appPolicies = AppPolicyResolver.encode(mapOf(
                "org.example.one" to Policy(Kind.FUZZY_PRIVACY),
                "org.example.two" to Policy(Kind.ROUTE)
            ))
        )
        val enhanced = report(config)
        assertTrue("policy_count=2\n" in enhanced)
        assertTrue("route_enabled=true\n" in enhanced)
        assertTrue("fuzzy_enabled=true\n" in enhanced)
        assertTrue("timer_enabled=false\n" in enhanced)
        assertTrue("auto_stop_enabled=true\n" in enhanced)
        val standalone = report(config.copy(workMode = WorkMode.STANDALONE, stopMinutes = 15))
        assertTrue("route_enabled=false\n" in standalone)
        assertTrue("fuzzy_enabled=false\n" in standalone)
        assertTrue("timer_enabled=true\n" in standalone)
        assertTrue("auto_stop_enabled=true\n" in standalone)
        assertTrue("fuzzy_enabled=true\n" in report(MockConfig(workMode = WorkMode.LSPOSED, fuzzyMode = "GRID_QUANTIZE")))
        assertTrue("route_enabled=true\n" in report(MockConfig(routeEnabled = true)))
    }
}
