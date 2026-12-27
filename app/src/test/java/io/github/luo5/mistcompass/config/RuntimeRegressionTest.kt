// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.SharedPreferences
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.service.RuntimeChanges
import io.github.luo5.mistcompass.service.SimulationControl
import io.github.luo5.mistcompass.service.StandaloneActions
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.PolylineRouteEngine
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RuntimeRegressionTest {
    private val active = MockConfig(enabled = true, configVersion = 12, updatedAt = 1234,
        targetPackages = setOf("org.example.user"), stopMinutes = 1)

    @Test fun hookExpiryStaysLatchedAcrossClockRollbackAndLossOfReadabilityClearsAllData() {
        val s = HookSnapshot()
        val shared = active.copy(workMode = WorkMode.LSPOSED, stopAtWall = 61000, stopAtElapsed = 60100)
        s.publish(shared)
        assertSame(shared, s.effective(60999, 60099))
        assertFalse(s.effective(61000, 60099).enabled)
        s.publish(shared)
        assertFalse(s.effective(60000, 60099).enabled)
        val newer = shared.copy(configVersion = 13, stopMinutes = 0)
        s.publish(newer)
        assertSame(newer, s.effective(100000, 100000))
        s.clear()
        assertEquals(MockConfig(), s.effective(100000, 100000))
    }

    @Test fun packageParsingRejectsOversizeListsAndIndividualNamesWithoutTruncatingIdentity() {
        val valid = "org." + "a".repeat(251)
        assertEquals(setOf(valid), ConfigManager.parseTargetPackages(valid + "," + valid + "x"))
        assertTrue(ConfigManager.parseTargetPackages(("org.example.user,").repeat(4000)).isEmpty())
        assertTrue(ConfigManager.normalizeConfig(active.copy(targetPackages = setOf(valid + "x"))).targetPackages.isEmpty())
    }

    @Test fun failedPermissionStopCanDisarmOnlyTheAffectedStandaloneRevision() {
        val s = ConfigSnapshot()
        assertFalse(s.stopLocally(12))
        s.publish(active)
        assertFalse(s.stopLocally(11))
        assertTrue(s.current()!!.enabled)
        assertTrue(s.stopLocally(12))
        assertFalse(s.current()!!.enabled)
        s.publish(active.copy(workMode = WorkMode.LSPOSED))
        assertFalse(s.stopLocally(12))
        assertTrue(s.current()!!.enabled)
    }

    @Test fun interruptedCrossProcessSaveRecoversOnlyNewerState() {
        val s = ConfigSnapshot()
        val marker = MockConfig(enabled = false, configVersion = 13, updatedAt = 1235)
        val enhanced = marker.copy(enabled = true, workMode = WorkMode.LSPOSED)
        assertSame(active, s.recover(active, marker.copy(configVersion = 11)))
        assertSame(active, s.recover(active, marker.copy(configVersion = 12, updatedAt = 1234)))
        assertSame(enhanced, s.recover(active, enhanced))
        assertEquals(active.copy(enabled = false, configVersion = 13, updatedAt = 1235), s.recover(active, marker))
        assertFalse(s.recover(active, marker.copy(enabled = true)).enabled)
    }

    @Test fun disablingClearsAllWorldReadableDataAndChecksCommitResult() {
        for (success in listOf(true, false)) {
            val data = mutableMapOf<String, Any>("targets" to active.targetPackages, "salt" to 2L, "route_path" to "s")
            val type = SharedPreferences.Editor::class.java
            val editor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, m, args ->
                when (m.name) {
                    "commit" -> success
                    "clear" -> { data.clear(); self }
                    "putLong", "putBoolean", "putString" -> { data[args[0] as String] = args[1]; self }
                    else -> error(m.name)
                }
            }
            val prefsType = SharedPreferences::class.java
            val prefs = Proxy.newProxyInstance(prefsType.classLoader, arrayOf(prefsType)) { _, method, _ ->
                check(method.name == "edit")
                editor
            } as SharedPreferences
            assertEquals(success, AppConfigStore.sanitizeDisabledWorldConfig(prefs, active))
            assertEquals(mapOf("work_mode" to "STANDALONE", "enabled" to false, "updated_at" to 1234L,
                "config_version" to 12L), data)
        }
    }

    @Test fun repeatedTicksShareDecodedRouteAndPoliciesUntilPublication() {
        val s = ConfigSnapshot()
        val path = PolylineRouteEngine.encode(List(2000) { LatLng(0.0, it * 0.001) })
        val c = active.copy(routePath = path, appPolicies = "org.example.user|PASSTHROUGH|0.0|0.0|1000")
        s.publish(c)
        assertEquals(2000, c.routeEngine.pointCount)
        assertEquals(1, c.policies.size)
        repeat(10000) {
            val hot = s.current()!!
            assertSame(c, hot)
            assertSame(c.routeEngine, hot.routeEngine)
            assertSame(c.policies, hot.policies)
        }
        s.publish(active)
        assertSame(active, s.current())
        assertEquals(2, s.current()!!.routeEngine.pointCount)
    }

    @Test fun racingStopAndSaveOnlyOneRevisionCanWin() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val s = ConfigSnapshot()
            s.publish(active)
            val start = CountDownLatch(1)
            val jobs = List(12) { i -> pool.submit<Boolean> {
                start.await()
                synchronized(s) {
                    if (!s.accepts(12L, i % 2 == 0, false)) false
                    else {
                        s.publish(active.copy(configVersion = 13L, enabled = i % 2 == 0))
                        true
                    }
                }
            } }
            start.countDown()
            assertEquals(1, jobs.count { it.get(5, TimeUnit.SECONDS) })
            assertFalse(s.accepts(12L, false, false))
            assertFalse(s.accepts(13L, true, true))
            assertTrue(s.accepts(13L, false, true))
        } finally { pool.shutdownNow() }
    }

    @Test fun simulationAndRecordingAdmissionAlwaysExcludeEachOther() {
        for (state in 0..7) {
            val enabled = state and 1 != 0
            val running = state and 2 != 0
            val recording = state and 4 != 0
            assertEquals(state == 0, RecordingGuard.available(enabled, running, recording))
            val c = active.copy(enabled = enabled)
            val armed = SimulationControl.transition(c, true, true, recording, true, 1000, 100)
            assertEquals(recording, armed == null)
            if (armed != null) assertFalse(RecordingGuard.available(armed.enabled, running, false))
            assertNull(SimulationControl.transition(c, true, false, recording, true, 1000, 100))
            assertNull(SimulationControl.transition(c, true, true, recording, false, 1000, 100))
            assertFalse(SimulationControl.transition(c, false, false, recording, false, 1000, 100)!!.enabled)
        }
    }

    @Test fun repeatedStartsDoNotExtendTimerAndFreshStartAtExpiryResetsProgress() {
        val c = active.copy(routePaused = true, routeOffsetMs = 3400, stopAtWall = 61000, stopAtElapsed = 60100)
        assertSame(c, SimulationControl.transition(c, true, true, false, true, 60999, 60099))
        val next = SimulationControl.transition(c, true, true, false, true, 61000, 60100)!!
        assertEquals(120100L, next.stopAtElapsed)
        assertFalse(next.routePaused)
        assertEquals(0L, next.routeOffsetMs)
        val empty = c.copy(workMode = WorkMode.LSPOSED, globalMode = false, targetPackages = emptySet())
        assertNull(SimulationControl.transition(empty, true, true, false, true, 1000, 100))
        val global = empty.copy(globalMode = true)
        assertSame(global, SimulationControl.transition(global, true, true, false, false, 1000, 100))
    }

    @Test fun staleNotificationCannotChangeAnotherSessionOrMode() {
        assertTrue(StandaloneActions.current(active, true, 42, 42))
        for (id in listOf(-1L, 0L, 41L, 43L)) assertFalse(StandaloneActions.current(active, true, 42, id))
        assertFalse(StandaloneActions.current(active, false, 42, 42))
        assertFalse(StandaloneActions.current(active, true, 0, 0))
        assertFalse(StandaloneActions.current(active.copy(enabled = false), true, 42, 42))
        assertFalse(StandaloneActions.current(active.copy(workMode = WorkMode.LSPOSED), true, 42, 42))
    }

    @Test fun partialProviderFailureRollsBackEvenIfPermissionWasRevoked() {
        var removed = 0
        assertTrue(StandaloneActions.enableProvider({}, { removed++ }))
        assertEquals(0, removed)
        assertFalse(StandaloneActions.enableProvider({ throw SecurityException() }, {
            removed++
            throw SecurityException()
        }))
        assertEquals(1, removed)
    }

    @Test fun observersAreDeduplicatedAndCanDetachDuringNotification() {
        var calls = 0
        lateinit var observer: () -> Unit
        observer = { calls++; RuntimeChanges.remove(observer) }
        RuntimeChanges.add(observer)
        RuntimeChanges.add(observer)
        try {
            repeat(2) { RuntimeChanges.notifyUi() }
            assertEquals(1, calls)
        } finally { RuntimeChanges.remove(observer) }
    }
}
